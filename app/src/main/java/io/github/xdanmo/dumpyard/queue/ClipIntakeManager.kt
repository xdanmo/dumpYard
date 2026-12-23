package io.github.xdanmo.dumpyard.queue

import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.data.buildIndexText
import io.github.xdanmo.dumpyard.data.toSavedClip
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.classifyDownloadError
import io.github.xdanmo.dumpyard.intake.ClipPlatform
import io.github.xdanmo.dumpyard.intake.classifyClipLink
import io.github.xdanmo.dumpyard.intake.extractShareUrl
import io.github.xdanmo.dumpyard.intake.resolveInstagramShareRedirect
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.search.EmbeddingIndex
import io.github.xdanmo.dumpyard.search.SearchThresholds
import io.github.xdanmo.dumpyard.search.rankSimilarVectors
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.LinkedHashMap

sealed interface IntakeEnqueueResult {
    data class Queued(val clip: SavedClip, val offlineSaved: Boolean, val waitingWifi: Boolean) : IntakeEnqueueResult
    data class Duplicate(val existingClip: SavedClip) : IntakeEnqueueResult
    data class Invalid(val reason: String) : IntakeEnqueueResult
}

sealed interface ProcessOutcome {
    data object Done : ProcessOutcome
    data class Permanent(val clipId: String) : ProcessOutcome
    data class RetryLater(val reason: DownloadErrorKind) : ProcessOutcome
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
    private val shareRedirectResolver: suspend (String) -> String? = ::resolveInstagramShareRedirect,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val immediateScope: CoroutineScope? = null,
    private val embeddingIndex: EmbeddingIndex? = null,
    private val onNotifyBatchComplete: () -> Unit = {},
    private val onNotifyAttention: (Int) -> Unit = {},
) {
    private val updateMutex = Mutex()
    private val processMutex = Mutex()
    private val queuedImmediateIds = Collections.synchronizedSet(HashSet<String>())
    private val immediateHandled = object : LinkedHashMap<String, ProcessOutcome>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProcessOutcome>?): Boolean = size > 64
    }
    private val _similarClipEvents = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 4)
    val similarClipEvents: SharedFlow<Pair<String, String>> = _similarClipEvents.asSharedFlow()

    @Volatile
    private var lastAutoUpdateAttemptMs: Long = -1L

    suspend fun intakeLink(rawInput: String, allowShareExtract: Boolean = false): IntakeEnqueueResult {
        val candidate = if (allowShareExtract) extractShareUrl(rawInput) else rawInput.trim()
        val initialParsed = classifyClipLink(candidate)
        if (initialParsed !is ClipLinkStatus.Ready) {
            val reason = if (initialParsed is ClipLinkStatus.Unsupported) {
                initialParsed.reason
            } else {
                "Paste a public Instagram Reel/post, YouTube Short, or YouTube video link."
            }
            return IntakeEnqueueResult.Invalid(reason)
        }

        val parsed = if (initialParsed.canonicalId.startsWith("instagram:share_") && networkStatus.isOnline()) {
            val resolvedUrl = withContext(ioDispatcher) {
                runCatchingCancellable { shareRedirectResolver(initialParsed.normalizedUrl) }.getOrNull()
            }
            val reclassified = resolvedUrl?.let(::classifyClipLink) as? ClipLinkStatus.Ready
            reclassified ?: initialParsed
        } else {
            initialParsed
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
        )

        val inserted = repository.insertNewSave(entity)
        if (!inserted) {
            repository.findByCanonicalId(parsed.canonicalId)?.let { existing ->
                return IntakeEnqueueResult.Duplicate(existing)
            }
        }

        AppDiagnostics.log("Intake", "Saved ${parsed.canonicalId} status=$initialStatus")
        workScheduler.enqueueIntake(entity.id, wifiOnly = requiresDownload && wifiOnly)
        if (online && !waitingWifi) {
            launchImmediate(entity.id)
        }
        return IntakeEnqueueResult.Queued(
            clip = entity.toSavedClip(),
            offlineSaved = !online,
            waitingWifi = waitingWifi,
        )
    }

    suspend fun retryClip(clipId: String): Boolean {
        val existing = repository.findEntityById(clipId) ?: return false
        val status = runCatching { ClipIntakeStatus.valueOf(existing.intakeStatus) }.getOrNull()
        // Never restart or cancel an actively running download/analysis job.
        if (status == ClipIntakeStatus.DOWNLOADING ||
            status == ClipIntakeStatus.ANALYZING ||
            status == ClipIntakeStatus.INDEXING
        ) {
            return true
        }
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
        if (requiresWifiWait(clipId)) {
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.FAILED,
                errorKind = DownloadErrorKind.NETWORK,
                errorMessage = "Waiting for Wi-Fi. Source link saved — tap Retry on Wi-Fi or change Settings.",
                retryActionLabel = "Retry now",
            )
            workScheduler.replaceIntake(clipId, wifiOnly = true)
            return false
        }

        repository.markStatus(id = clipId, status = ClipIntakeStatus.QUEUED)
        immediateHandled.remove(clipId)
        workScheduler.replaceIntake(clipId, wifiOnly = clipId.startsWith("instagram:") && preferences.wifiOnlyDownloads.value)
        launchImmediate(clipId)
        AppDiagnostics.log("Queue", "Enqueued $clipId")
        return true
    }

    suspend fun reanalyzeClip(clipId: String): Boolean = retryClip(clipId)

    suspend fun retryAllFailed(): Int {
        val failedIds = repository.findRetryableFailedIds()
        if (failedIds.isEmpty() || !networkStatus.isOnline()) return 0
        var enqueued = 0
        failedIds.forEach { id ->
            if (requiresWifiWait(id)) {
                repository.markStatus(
                    id = id,
                    status = ClipIntakeStatus.FAILED,
                    errorKind = DownloadErrorKind.NETWORK,
                    errorMessage = "Waiting for Wi-Fi. Source link saved — tap Retry on Wi-Fi or change Settings.",
                    retryActionLabel = "Retry now",
                )
                workScheduler.replaceIntake(id, wifiOnly = true)
            } else {
                repository.markStatus(id = id, status = ClipIntakeStatus.QUEUED)
                immediateHandled.remove(id)
                workScheduler.replaceIntake(id, wifiOnly = id.startsWith("instagram:") && preferences.wifiOnlyDownloads.value)
                launchImmediate(id)
                enqueued += 1
            }
        }
        AppDiagnostics.log("Queue", "Retry-all enqueued $enqueued items")
        return enqueued
    }

    suspend fun resumePendingJobs(onlyStale: Boolean = false): Int {
        val staleCutoff = if (onlyStale) clockMs() - STUCK_JOB_THRESHOLD_MS else null
        val pendingIds = repository.findPendingRecoveryIds(includeQuota = false, staleBeforeMs = staleCutoff)
        if (pendingIds.isEmpty()) return 0
        val wifiOnly = preferences.wifiOnlyDownloads.value
        pendingIds.forEach { id ->
            repository.markStatus(id = id, status = ClipIntakeStatus.QUEUED)
            immediateHandled.remove(id)
            val needsDownload = id.startsWith("instagram:")
            workScheduler.replaceIntake(id, wifiOnly = needsDownload && wifiOnly)
            if (canRunImmediately(id, wifiOnly)) {
                launchImmediate(id)
            }
        }
        AppDiagnostics.log("Queue", "Recovered ${pendingIds.size} interrupted queue items")
        return pendingIds.size
    }

    /** Wakes QUEUED items that are idle after background scheduling or reconnect without disturbing active jobs. */
    suspend fun kickQueuedJobs(): Int {
        if (!networkStatus.isOnline()) return 0
        val wifiOnly = preferences.wifiOnlyDownloads.value
        val queuedIds = repository.findQueuedIds()
        var kicked = 0
        queuedIds.forEach { id ->
            if (!queuedImmediateIds.contains(id) && canRunImmediately(id, wifiOnly)) {
                immediateHandled.remove(id)
                val needsDownload = id.startsWith("instagram:")
                workScheduler.replaceIntake(id, wifiOnly = needsDownload && wifiOnly)
                launchImmediate(id)
                kicked += 1
            }
        }
        return kicked
    }

    private fun requiresWifiWait(clipId: String): Boolean =
        clipId.startsWith("instagram:") &&
            preferences.wifiOnlyDownloads.value &&
            !networkStatus.isUnmetered()

    private fun canRunImmediately(clipId: String, wifiOnly: Boolean): Boolean {
        if (!networkStatus.isOnline()) return false
        val needsDownload = clipId.startsWith("instagram:")
        return !needsDownload || !wifiOnly || networkStatus.isUnmetered()
    }

    private fun launchImmediate(clipId: String) {
        val scope = immediateScope ?: return
        if (!queuedImmediateIds.add(clipId)) return
        scope.launch {
            try {
                val (outcome, executed) = processClipInternal(
                    clipId = clipId,
                    onlyIfStatus = setOf(ClipIntakeStatus.QUEUED),
                    recordImmediate = true,
                )
                if (executed && outcome !is ProcessOutcome.RetryLater) {
                    workScheduler.cancelIntake(clipId)
                    notifyOutcomeIfIdle(outcome)
                }
            } catch (ce: CancellationException) {
                withContext(NonCancellable) { markInterrupted(clipId) }
                throw ce
            } catch (t: Throwable) {
                AppDiagnostics.logError("IntakeNow", t)
                markFailed(clipId, t)
                workScheduler.cancelIntake(clipId)
                onNotifyAttention(failedCount().coerceAtLeast(1))
            } finally {
                queuedImmediateIds.remove(clipId)
            }
        }
    }

    internal suspend fun notifyOutcomeIfIdle(
        outcome: ProcessOutcome,
        onComplete: () -> Unit = onNotifyBatchComplete,
        onAttention: (Int) -> Unit = onNotifyAttention,
    ) {
        when (outcome) {
            ProcessOutcome.Done -> if (!hasActiveQueuedJobs()) {
                val failed = failedCount()
                if (failed > 0) onAttention(failed) else onComplete()
            }
            is ProcessOutcome.Permanent -> if (!hasActiveQueuedJobs()) {
                onAttention(failedCount().coerceAtLeast(1))
            }
            is ProcessOutcome.RetryLater -> Unit
        }
    }

    suspend fun recoverStuckJobs(): Int = resumePendingJobs(onlyStale = true)

    suspend fun hasActiveQueuedJobs(): Boolean = repository.findPendingRecoveryIds(includeQuota = true).isNotEmpty()

    suspend fun failedCount(): Int = repository.findRetryableFailedIds().size

    suspend fun markInterrupted(clipId: String) {
        val existing = repository.findEntityById(clipId) ?: return
        val st = existing.intakeStatus
        if (st == ClipIntakeStatus.DOWNLOADING.name ||
            st == ClipIntakeStatus.ANALYZING.name ||
            st == ClipIntakeStatus.INDEXING.name
        ) {
            repository.markStatus(clipId, ClipIntakeStatus.QUEUED)
        }
    }

    suspend fun markFailed(clipId: String, t: Throwable) {
        val key = preferences.readKeyForRequest()
        val msg = AppDiagnostics.scrub(t.message ?: "Processing failed unexpectedly. Tap Retry.", secret = key)
        repository.markStatus(
            id = clipId,
            status = ClipIntakeStatus.FAILED,
            errorKind = DownloadErrorKind.UNKNOWN,
            errorMessage = msg,
            retryActionLabel = "Retry now",
        )
    }

    suspend fun markGaveUp(clipId: String, reason: DownloadErrorKind) {
        val msg = if (reason == DownloadErrorKind.GEMINI_QUOTA) {
            "Gemini quota still exhausted. Daily limits reset later; tap Retry."
        } else {
            "Could not complete after repeated retries. Check internet and tap Retry."
        }
        repository.markStatus(
            id = clipId,
            status = ClipIntakeStatus.FAILED,
            errorKind = reason,
            errorMessage = msg,
            retryActionLabel = "Retry now",
        )
    }

    suspend fun reembedClip(clipId: String) {
        val entity = repository.findEntityById(clipId) ?: return
        val key = preferences.readKeyForRequest() ?: return
        if (!networkStatus.isOnline() || entity.searchDocument.isBlank()) return
        val vector = embedder.embed(entity.searchDocument, key, isQuery = false)
        if (vector != null) {
            repository.updateEmbedding(clipId, vector)
        } else {
            workScheduler.enqueueEmbeddingBackfill()
        }
    }

    /** Executes one clip sequentially: direct YouTube->Gemini OR temp audio+video MP4->Gemini->embed->delete temp file. */
    suspend fun processClip(
        clipId: String,
        onStage: suspend (String) -> Unit = {},
    ): ProcessOutcome = processClipInternal(clipId, onStage).first

    internal suspend fun processQueuedWork(
        clipId: String,
        runAttemptCount: Int,
        onStage: suspend (String) -> Unit = {},
    ): ProcessOutcome = processClipInternal(
        clipId = clipId,
        onStage = onStage,
        consumeImmediate = runAttemptCount == 0,
    ).first

    private suspend fun processClipInternal(
        clipId: String,
        onStage: suspend (String) -> Unit = {},
        onlyIfStatus: Set<ClipIntakeStatus>? = null,
        recordImmediate: Boolean = false,
        consumeImmediate: Boolean = false,
    ): Pair<ProcessOutcome, Boolean> = processMutex.withLock {
        if (consumeImmediate) {
            immediateHandled.remove(clipId)?.let { return it to false }
        } else if (!recordImmediate) {
            immediateHandled.remove(clipId)
        }
        val entity = repository.findEntityById(clipId) ?: return ProcessOutcome.Done to false
        val currentStatus = runCatching { ClipIntakeStatus.valueOf(entity.intakeStatus) }.getOrNull()
        if (currentStatus == ClipIntakeStatus.READY) return ProcessOutcome.Done to false
        if (onlyIfStatus != null && currentStatus !in onlyIfStatus) {
            val outcome = when (currentStatus) {
                ClipIntakeStatus.WAITING_QUOTA -> ProcessOutcome.RetryLater(DownloadErrorKind.GEMINI_QUOTA)
                ClipIntakeStatus.FAILED -> ProcessOutcome.Permanent(clipId)
                else -> ProcessOutcome.Done
            }
            return outcome to false
        }
        val apiKey = preferences.readKeyForRequest()
        if (apiKey.isNullOrBlank()) {
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.FAILED,
                errorKind = DownloadErrorKind.GEMINI_AUTH,
                errorMessage = "Add your Gemini API key in Settings before analyzing videos.",
                retryActionLabel = "Retry now",
            )
            return ProcessOutcome.Permanent(clipId).also {
                if (recordImmediate) immediateHandled[clipId] = it
            } to true
        }

        if (!networkStatus.isOnline()) {
            repository.markStatus(clipId, ClipIntakeStatus.QUEUED)
            return ProcessOutcome.RetryLater(DownloadErrorKind.NETWORK).also {
                if (recordImmediate) immediateHandled[clipId] = it
            } to true
        }

        val model = preferences.modelName.value
        val existingTags = repository.topExistingTags()
        val result = if (entity.platform == ClipPlatform.YOUTUBE.name) {
            processYouTubeClip(entity, apiKey, model, existingTags, onStage)
        } else {
            downloadTempThenAnalyze(entity, apiKey, model, existingTags, onStage)
        }

        val outcome = when (result) {
            is VideoAnalysisResult.Success -> {
                preferences.consecutiveDownloadFailures = 0
                onStage("Indexing search…")
                repository.markStatus(clipId, ClipIntakeStatus.INDEXING)
                val doc = buildIndexText(
                    result.analysis.title,
                    result.analysis.summary,
                    result.analysis.mentions,
                    result.analysis.tags,
                )
                val vector = embedder.embed(doc, apiKey, isQuery = false)
                repository.saveAnalysisResult(clipId, result.analysis, vector)
                if (vector != null) {
                    val similarId = if (embeddingIndex != null) {
                        embeddingIndex.findClosestDuplicate(clipId, vector)
                    } else {
                        rankSimilarVectors(
                            targetVector = vector,
                            vectors = repository.listAllEmbeddings(),
                            excludeId = clipId,
                            minSimilarity = SearchThresholds.NEAR_DUPLICATE_NOTIFY_THRESHOLD,
                            limit = 1,
                        ).firstOrNull()
                    }
                    if (similarId != null) {
                        val similarTitle = repository.findEntityById(similarId)?.title
                        if (!similarTitle.isNullOrBlank()) {
                            _similarClipEvents.tryEmit(similarId to similarTitle)
                        }
                    }
                } else {
                    workScheduler.enqueueEmbeddingBackfill()
                }
                AppDiagnostics.log("Analyze", "Completed $clipId (embedded=${vector != null})")
                ProcessOutcome.Done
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
                if (quotaWait) ProcessOutcome.RetryLater(DownloadErrorKind.GEMINI_QUOTA) else ProcessOutcome.Permanent(clipId)
            }
        }
        if (recordImmediate && outcome !is ProcessOutcome.Done) {
            immediateHandled[clipId] = outcome
        }
        return outcome to true
    }

    private suspend fun processYouTubeClip(
        entity: ClipEntity,
        apiKey: String,
        model: String,
        existingTags: List<String>,
        onStage: suspend (String) -> Unit,
    ): VideoAnalysisResult {
        onStage("Analyzing with Gemini…")
        repository.markStatus(entity.id, ClipIntakeStatus.ANALYZING)
        val videoId = entity.canonicalId.removePrefix("youtube:")
        val directUrl = if (videoId.isNotBlank() && entity.canonicalId.startsWith("youtube:")) {
            "https://www.youtube.com/watch?v=$videoId"
        } else {
            entity.normalizedUrl
        }
        val directResult = analyzeWithQuotaFallback(model) { activeModel ->
            videoAnalyzer.analyzeYouTubeUrl(directUrl, apiKey, activeModel, existingTags)
        }
        if (directResult is VideoAnalysisResult.Failure && directResult.canFallbackDownload) {
            AppDiagnostics.log("Analyze", "YouTube direct failed, falling back to temp download for ${entity.id}")
            return downloadTempThenAnalyze(entity, apiKey, model, existingTags, onStage)
        }
        return directResult
    }

    private suspend fun downloadTempThenAnalyze(
        entity: ClipEntity,
        apiKey: String,
        model: String,
        existingTags: List<String>,
        onStage: suspend (String) -> Unit,
    ): VideoAnalysisResult {
        onStage("Downloading video…")
        repository.markStatus(entity.id, ClipIntakeStatus.DOWNLOADING)
        val cookies = if (entity.platform == ClipPlatform.INSTAGRAM.name) preferences.readCookiesForRequest() else null
        val downloadResult = runWithAutoUpdateFallback {
            downloader.downloadTempMp4(entity.normalizedUrl, entity.canonicalId, cookies)
        }
        val tempDownload = downloadResult.getOrElse { err ->
            val info = classifyDownloadError(err.message, networkStatus.isOnline())
            if (info.kind == DownloadErrorKind.EXTRACTOR_OUTDATED) {
                preferences.consecutiveDownloadFailures += 1
            }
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
            onStage("Analyzing with Gemini…")
            repository.markStatus(entity.id, ClipIntakeStatus.ANALYZING)
            analyzeWithQuotaFallback(model) { activeModel ->
                videoAnalyzer.analyzeVideoFile(tempFile, apiKey, activeModel, existingTags)
            }
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private suspend fun analyzeWithQuotaFallback(
        selectedModel: String,
        runWithModel: suspend (String) -> VideoAnalysisResult,
    ): VideoAnalysisResult {
        val primary = runWithModel(selectedModel)
        if (primary is VideoAnalysisResult.Failure &&
            primary.errorKind == DownloadErrorKind.GEMINI_QUOTA &&
            !selectedModel.equals(AppPreferences.DEFAULT_MODEL, ignoreCase = true)
        ) {
            AppDiagnostics.log(
                "Analyze",
                "Model $selectedModel hit quota/capacity; retrying with ${AppPreferences.DEFAULT_MODEL}",
            )
            return runWithModel(AppPreferences.DEFAULT_MODEL)
        }
        return primary
    }

    suspend fun refreshDownloaderVersion(): String? = updateMutex.withLock {
        val version = downloader.currentVersion()
        if (!version.isNullOrBlank()) {
            preferences.recordDownloaderStatus(version, preferences.lastYtdlpUpdateCheckMs.value)
        }
        version
    }

    suspend fun clearTempMediaCache() {
        processMutex.withLock {
            runCatching { downloader.clearTempCache() }
        }
    }

    suspend fun checkWeeklyUpdateIfDue(): DownloaderUpdateResult? {
        if (!preferences.autoUpdateDownloader.value || !networkStatus.isOnline() || !isWeeklyCheckDue()) return null
        return updateDownloader()
    }

    suspend fun updateDownloader(): DownloaderUpdateResult = updateMutex.withLock {
        if (!networkStatus.isOnline()) {
            return@withLock DownloaderUpdateResult.Failed("Offline — connect to internet to update yt-dlp.")
        }
        val beforeVersion = downloader.currentVersion()
        val result = downloader.updateBinary()
        val now = clockMs()
        when (result) {
            is DownloaderUpdateResult.Updated -> {
                preferences.consecutiveDownloadFailures = 0
                preferences.recordDownloaderStatus(result.version, now)
                AppDiagnostics.log(
                    "Downloader",
                    "Updated yt-dlp from ${beforeVersion ?: "unknown"} to ${result.version ?: "latest"}",
                )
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
            val autoUpdateAllowed = preferences.autoUpdateDownloader.value
            val lastCheck = preferences.lastYtdlpUpdateCheckMs.value
            val weeklyStale = autoUpdateAllowed && lastCheck > 0L && (clockMs() - lastCheck) >= AppPreferences.WEEKLY_UPDATE_INTERVAL_MS
            val canAttemptUpdate = lastAutoUpdateAttemptMs < 0L || (clockMs() - lastAutoUpdateAttemptMs) >= 3_600_000L
            val hitFailureThreshold = autoUpdateAllowed && (preferences.consecutiveDownloadFailures + 1) % AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD == 0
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

    companion object {
        private const val STUCK_JOB_THRESHOLD_MS = 15L * 60L * 1_000L
    }
}
