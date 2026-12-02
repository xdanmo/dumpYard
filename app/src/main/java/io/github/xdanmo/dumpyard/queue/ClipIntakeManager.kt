package io.github.xdanmo.dumpyard.queue

import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.data.toSavedClip
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.classifyDownloadError
import io.github.xdanmo.dumpyard.intake.ClipPlatform
import io.github.xdanmo.dumpyard.intake.classifyClipLink
import io.github.xdanmo.dumpyard.intake.extractShareUrl
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

sealed interface IntakeEnqueueResult {
    data class Queued(val clip: SavedClip, val offlineSaved: Boolean, val waitingWifi: Boolean) : IntakeEnqueueResult
    data class Duplicate(val existingClip: SavedClip) : IntakeEnqueueResult
    data class Invalid(val reason: String) : IntakeEnqueueResult
}

/**
 * Coordinates single-job video intake:
 * - YouTube Shorts/Videos go straight to Gemini by URL (fallback download only if direct fetch fails).
 * - Instagram Reels download a compact temp MP4 with audio -> Gemini Files API -> immediate file deletion.
 * - Indexes embeddings (when online) + FTS text, handles 429 quota requeueing, startup recovery, and re-analysis.
 */
class ClipIntakeManager(
    private val repository: ClipRepository,
    private val downloader: MediaDownloader,
    private val videoAnalyzer: VideoAnalyzer,
    private val preferences: AppPreferences,
    private val networkStatus: NetworkStatusProvider,
    private val workScheduler: WorkScheduler,
    private val embedder: TextEmbedder = TextEmbedder { _, _, _ -> null },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val updateMutex = Mutex()
    private val processMutex = Mutex()

    @Volatile
    private var lastAutoUpdateAttemptMs: Long = -1L

    suspend fun intakeLink(rawInput: String, allowShareExtract: Boolean = false): IntakeEnqueueResult {
        val candidate = if (allowShareExtract) extractShareUrl(rawInput) else rawInput.trim()
        val parsed = classifyClipLink(candidate)
        if (parsed !is ClipLinkStatus.Ready) {
            val reason = if (parsed is ClipLinkStatus.Unsupported) {
                parsed.reason
            } else {
                "Paste a public Instagram Reel, YouTube Short, or YouTube video link."
            }
            return IntakeEnqueueResult.Invalid(reason)
        }

        repository.findByCanonicalId(parsed.canonicalId)?.let { existing ->
            return IntakeEnqueueResult.Duplicate(existing)
        }

        val now = clockMs()
        val online = networkStatus.isOnline()
        val requiresDownload = parsed.platform == ClipPlatform.INSTAGRAM
        val wifiOnly = preferences.wifiOnlyDownloads.value
        val waitingWifi = requiresDownload && online && wifiOnly && !networkStatus.isUnmetered()

        val initialStatus: ClipIntakeStatus
        val initialErrorKind: DownloadErrorKind?
        val initialErrorMessage: String?
        val initialRetryLabel: String?

        when {
            !online -> {
                initialStatus = ClipIntakeStatus.FAILED
                initialErrorKind = DownloadErrorKind.NETWORK
                initialErrorMessage = "Offline — source link saved. Tap Retry once internet connects."
                initialRetryLabel = "Retry now"
            }
            waitingWifi -> {
                initialStatus = ClipIntakeStatus.FAILED
                initialErrorKind = DownloadErrorKind.NETWORK
                initialErrorMessage = "Waiting for Wi-Fi. Source link saved — tap Retry on Wi-Fi or change Settings."
                initialRetryLabel = "Retry now"
            }
            else -> {
                initialStatus = ClipIntakeStatus.QUEUED
                initialErrorKind = null
                initialErrorMessage = null
                initialRetryLabel = null
            }
        }

        val entity = ClipEntity(
            id = parsed.canonicalId,
            canonicalId = parsed.canonicalId,
            platform = parsed.platform.name,
            kind = parsed.kind.name,
            normalizedUrl = parsed.normalizedUrl,
            intakeStatus = initialStatus.name,
            createdAtMs = now,
            updatedAtMs = now,
            title = "Saved ${parsed.kind.label}",
            errorKind = initialErrorKind?.name,
            errorMessage = initialErrorMessage,
            retryActionLabel = initialRetryLabel,
            isSample = false,
        )

        val inserted = repository.insertNewSave(entity)
        if (!inserted) {
            repository.findByCanonicalId(parsed.canonicalId)?.let { existing ->
                return IntakeEnqueueResult.Duplicate(existing)
            }
        }

        AppDiagnostics.log("Intake", "Saved ${parsed.canonicalId} status=$initialStatus")
        workScheduler.enqueueIntake(entity.id, wifiOnly = requiresDownload && wifiOnly)
        return IntakeEnqueueResult.Queued(
            clip = entity.toSavedClip(),
            offlineSaved = !online,
            waitingWifi = waitingWifi,
        )
    }

    suspend fun retryClip(clipId: String): Boolean {
        val existing = repository.findEntityById(clipId) ?: return false
        if (!networkStatus.isOnline()) {
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.FAILED,
                errorKind = DownloadErrorKind.NETWORK,
                errorMessage = "Still offline — source link saved. Retry when back online.",
                retryActionLabel = "Retry now",
            )
            return false
        }

        repository.markStatus(id = clipId, status = ClipIntakeStatus.QUEUED)
        workScheduler.enqueueIntake(clipId, wifiOnly = false)
        AppDiagnostics.log("Queue", "Re-enqueued $clipId")
        return true
    }

    suspend fun reanalyzeClip(clipId: String): Boolean = retryClip(clipId)

    suspend fun retryAllFailed(): Int {
        val failedIds = repository.findRetryableFailedIds()
        if (failedIds.isEmpty() || !networkStatus.isOnline()) return 0
        var enqueued = 0
        failedIds.forEach { id ->
            repository.markStatus(id = id, status = ClipIntakeStatus.QUEUED)
            workScheduler.enqueueIntake(id, wifiOnly = false)
            enqueued += 1
        }
        AppDiagnostics.log("Queue", "Retry-all enqueued $enqueued items")
        return enqueued
    }

    suspend fun resumePendingJobs(): Int {
        val pendingIds = repository.findPendingRecoveryIds()
        if (pendingIds.isEmpty()) return 0
        val wifiOnly = preferences.wifiOnlyDownloads.value
        pendingIds.forEach { id ->
            repository.markStatus(id = id, status = ClipIntakeStatus.QUEUED)
            val needsDownload = id.startsWith("instagram:")
            workScheduler.enqueueIntake(id, wifiOnly = needsDownload && wifiOnly)
        }
        AppDiagnostics.log("Queue", "Recovered ${pendingIds.size} interrupted queue items on startup")
        return pendingIds.size
    }

    suspend fun hasActiveQueuedJobs(): Boolean = repository.findPendingRecoveryIds(includeQuota = true).isNotEmpty()

    suspend fun reembedClip(clipId: String) {
        val entity = repository.findEntityById(clipId) ?: return
        val key = preferences.readKeyForRequest() ?: return
        if (!networkStatus.isOnline() || entity.searchDocument.isBlank()) return
        val vector = embedder.embed(entity.searchDocument, key, isQuery = false) ?: return
        repository.updateEmbedding(clipId, vector)
    }

    suspend fun backfillMissingEmbeddings(limit: Int = 10): Int {
        val key = preferences.readKeyForRequest() ?: return 0
        if (!networkStatus.isOnline()) return 0
        var updated = 0
        repository.listExportableEntities()
            .filter { it.intakeStatus == ClipIntakeStatus.READY.name && it.embeddingText.isNullOrBlank() }
            .take(limit)
            .forEach { row ->
                val vec = embedder.embed(row.searchDocument, key, isQuery = false)
                if (vec != null) {
                    repository.updateEmbedding(row.id, vec)
                    updated += 1
                }
            }
        return updated
    }

    /** Executes one clip sequentially: direct YouTube->Gemini OR temp audio+video MP4->Gemini->embed->delete temp file. */
    suspend fun processClip(clipId: String): Boolean = processMutex.withLock {
        val entity = repository.findEntityById(clipId) ?: return true
        val apiKey = preferences.readKeyForRequest()
        if (apiKey.isNullOrBlank()) {
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.FAILED,
                errorKind = DownloadErrorKind.GEMINI_AUTH,
                errorMessage = "Add your Gemini API key in Settings before analyzing videos.",
                retryActionLabel = "Retry now",
            )
            return false
        }

        if (!networkStatus.isOnline()) {
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.FAILED,
                errorKind = DownloadErrorKind.NETWORK,
                errorMessage = "Offline — source link saved. Tap Retry once online.",
                retryActionLabel = "Retry now",
            )
            return false
        }

        val model = preferences.modelName.value
        val existingTags = repository.topExistingTags()
        val result = if (entity.platform == ClipPlatform.YOUTUBE.name) {
            processYouTubeClip(entity, apiKey, model, existingTags)
        } else {
            downloadTempThenAnalyze(entity, apiKey, model, existingTags)
        }

        return when (result) {
            is VideoAnalysisResult.Success -> {
                preferences.consecutiveDownloadFailures = 0
                repository.markStatus(clipId, ClipIntakeStatus.INDEXING)
                val doc = buildEmbeddingSourceText(result.analysis)
                val vector = embedder.embed(doc, apiKey, isQuery = false)
                repository.saveAnalysisResult(clipId, result.analysis, vector)
                AppDiagnostics.log("Analyze", "Completed $clipId (embedded=${vector != null})")
                true
            }
            is VideoAnalysisResult.Failure -> {
                val quotaWait = result.errorKind == DownloadErrorKind.GEMINI_QUOTA
                repository.markStatus(
                    id = clipId,
                    status = if (quotaWait) ClipIntakeStatus.WAITING_QUOTA else ClipIntakeStatus.FAILED,
                    errorKind = result.errorKind,
                    errorMessage = result.message,
                    retryActionLabel = result.retryActionLabel,
                )
                AppDiagnostics.log("Analyze", "Failed $clipId kind=${result.errorKind}: ${result.message}", secret = apiKey)
                if (quotaWait) {
                    workScheduler.enqueueDelayedRetry(
                        clipId = clipId,
                        wifiOnly = entity.platform == ClipPlatform.INSTAGRAM.name && preferences.wifiOnlyDownloads.value,
                        delayMinutes = QUOTA_RETRY_DELAY_MINUTES,
                    )
                }
                false
            }
        }
    }

    private suspend fun processYouTubeClip(
        entity: ClipEntity,
        apiKey: String,
        model: String,
        existingTags: List<String>,
    ): VideoAnalysisResult {
        repository.markStatus(entity.id, ClipIntakeStatus.ANALYZING)
        val videoId = entity.canonicalId.removePrefix("youtube:")
        val directUrl = if (videoId.isNotBlank() && entity.canonicalId.startsWith("youtube:")) {
            "https://www.youtube.com/watch?v=$videoId"
        } else {
            entity.normalizedUrl
        }
        val directResult = videoAnalyzer.analyzeYouTubeUrl(directUrl, apiKey, model, existingTags)
        if (directResult is VideoAnalysisResult.Failure && directResult.canFallbackDownload) {
            AppDiagnostics.log("Analyze", "YouTube direct failed, falling back to temp download for ${entity.id}")
            return downloadTempThenAnalyze(entity, apiKey, model, existingTags)
        }
        return directResult
    }

    private suspend fun downloadTempThenAnalyze(
        entity: ClipEntity,
        apiKey: String,
        model: String,
        existingTags: List<String>,
    ): VideoAnalysisResult {
        repository.markStatus(entity.id, ClipIntakeStatus.DOWNLOADING)
        val cookies = preferences.readCookiesForRequest()
        val downloadResult = runWithAutoUpdateFallback {
            downloader.downloadTempMp4(entity.normalizedUrl, entity.canonicalId, cookies)
        }
        val tempDownload = downloadResult.getOrElse { err ->
            preferences.consecutiveDownloadFailures += 1
            val info = classifyDownloadError(err.message, networkStatus.isOnline())
            return VideoAnalysisResult.Failure(
                errorKind = info.kind,
                message = info.message,
                retryActionLabel = info.retryActionLabel,
            )
        }

        val tempFile = File(tempDownload.filePath)
        return try {
            if (!tempDownload.hasAudioTrack) {
                return VideoAnalysisResult.Failure(
                    errorKind = DownloadErrorKind.UNSUPPORTED,
                    message = "Downloaded video had no audio track. Retry or share a clip with audio.",
                    retryActionLabel = "Retry now",
                )
            }
            repository.markStatus(entity.id, ClipIntakeStatus.ANALYZING)
            videoAnalyzer.analyzeVideoFile(tempFile, apiKey, model, existingTags)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    suspend fun refreshDownloaderVersion(): String? {
        val version = downloader.currentVersion()
        if (!version.isNullOrBlank()) {
            preferences.recordDownloaderStatus(version, preferences.lastYtdlpUpdateCheckMs.value)
        }
        return version
    }

    suspend fun clearTempMediaCache() {
        processMutex.withLock {
            runCatching { downloader.clearTempCache() }
        }
    }

    suspend fun checkWeeklyUpdateIfDue(): DownloaderUpdateResult? {
        if (!networkStatus.isOnline() || !isWeeklyCheckDue()) return null
        return updateDownloader()
    }

    suspend fun updateDownloader(): DownloaderUpdateResult = updateMutex.withLock {
        if (!networkStatus.isOnline()) {
            return@withLock DownloaderUpdateResult.Failed("Offline — connect to internet to update yt-dlp.")
        }
        val result = downloader.updateBinary()
        val now = clockMs()
        when (result) {
            is DownloaderUpdateResult.Updated -> {
                preferences.consecutiveDownloadFailures = 0
                preferences.recordDownloaderStatus(result.version, now)
                AppDiagnostics.log("Downloader", "Updated yt-dlp to ${result.version}")
            }
            is DownloaderUpdateResult.AlreadyUpToDate -> {
                preferences.consecutiveDownloadFailures = 0
                preferences.recordDownloaderStatus(result.version, now)
            }
            is DownloaderUpdateResult.Failed -> {
                AppDiagnostics.log("Downloader", "Update failed: ${result.message}")
            }
        }
        result
    }

    private suspend fun <T> runWithAutoUpdateFallback(block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (firstErr: Throwable) {
            val lastCheck = preferences.lastYtdlpUpdateCheckMs.value
            val weeklyStale = lastCheck > 0L && (clockMs() - lastCheck) >= AppPreferences.WEEKLY_UPDATE_INTERVAL_MS
            val canAttemptUpdate = lastAutoUpdateAttemptMs < 0L || (clockMs() - lastAutoUpdateAttemptMs) >= 3_600_000L
            val hitFailureThreshold = (preferences.consecutiveDownloadFailures + 1) % AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD == 0
            val shouldTryAutoUpdate = networkStatus.isOnline() && canAttemptUpdate && (hitFailureThreshold || weeklyStale)
            if (shouldTryAutoUpdate) {
                lastAutoUpdateAttemptMs = clockMs()
                val updated = updateDownloader() is DownloaderUpdateResult.Updated
                if (updated) {
                    return try {
                        Result.success(block())
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (retryErr: Throwable) {
                        Result.failure(retryErr)
                    }
                }
            }
            Result.failure(firstErr)
        }
    }

    private fun isWeeklyCheckDue(): Boolean {
        val last = preferences.lastYtdlpUpdateCheckMs.value
        return last <= 0L || (clockMs() - last) >= AppPreferences.WEEKLY_UPDATE_INTERVAL_MS
    }

    private fun buildEmbeddingSourceText(analysis: GeminiVideoAnalysis): String =
        (listOf(analysis.title, analysis.summary) + analysis.mentions + analysis.tags)
            .filter { it.isNotBlank() }
            .joinToString("\n")

    companion object {
        private const val QUOTA_RETRY_DELAY_MINUTES = 10L
    }
}
