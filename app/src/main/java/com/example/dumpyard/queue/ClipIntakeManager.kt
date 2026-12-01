package com.example.dumpyard.queue

import com.example.dumpyard.data.ClipEntity
import com.example.dumpyard.data.ClipIntakeStatus
import com.example.dumpyard.data.ClipRepository
import com.example.dumpyard.data.DownloadErrorKind
import com.example.dumpyard.data.toSavedClip
import com.example.dumpyard.downloader.DownloaderUpdateResult
import com.example.dumpyard.downloader.MediaDownloader
import com.example.dumpyard.downloader.classifyDownloadError
import com.example.dumpyard.intake.classifyClipLink
import com.example.dumpyard.intake.extractShareUrl
import com.example.dumpyard.library.ClipLinkStatus
import com.example.dumpyard.library.SavedClip
import com.example.dumpyard.settings.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface IntakeEnqueueResult {
    data class Queued(val clip: SavedClip, val offlineSaved: Boolean, val waitingWifi: Boolean) : IntakeEnqueueResult
    data class Duplicate(val existingClip: SavedClip) : IntakeEnqueueResult
    data class Invalid(val reason: String) : IntakeEnqueueResult
}

/** Coordinates deduplicating link intake, metadata-first persistence, capped MP4 downloads, and yt-dlp updates. */
class ClipIntakeManager(
    private val repository: ClipRepository,
    private val downloader: MediaDownloader,
    private val preferences: AppPreferences,
    private val networkStatus: NetworkStatusProvider,
    private val workScheduler: WorkScheduler,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val updateMutex = Mutex()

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
        val wifiOnly = preferences.wifiOnlyDownloads.value
        val waitingWifi = online && wifiOnly && !networkStatus.isUnmetered()

        val initialStatus: ClipIntakeStatus
        val initialErrorKind: DownloadErrorKind?
        val initialErrorMessage: String?
        val initialRetryLabel: String?

        when {
            !online -> {
                initialStatus = ClipIntakeStatus.FAILED
                initialErrorKind = DownloadErrorKind.NETWORK
                initialErrorMessage = "Offline — item saved locally. Tap Retry once internet connects."
                initialRetryLabel = "Retry now"
            }
            waitingWifi -> {
                initialStatus = ClipIntakeStatus.FAILED
                initialErrorKind = DownloadErrorKind.NETWORK
                initialErrorMessage = "Waiting for Wi-Fi. Saved locally — tap Retry on Wi-Fi or change Settings."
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
            rawSharedUrl = rawInput.trim(),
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

        workScheduler.enqueueIntake(entity.id, wifiOnly = wifiOnly)
        return IntakeEnqueueResult.Queued(
            clip = entity.toSavedClip(),
            offlineSaved = !online,
            waitingWifi = waitingWifi,
        )
    }

    suspend fun retryClip(clipId: String): Boolean {
        val existing = repository.findEntityById(clipId) ?: return false
        val hasMetadata = existing.hasSavedMetadata()
        if (!networkStatus.isOnline()) {
            repository.markStatus(
                id = clipId,
                status = if (hasMetadata) ClipIntakeStatus.METADATA_ONLY else ClipIntakeStatus.FAILED,
                errorKind = DownloadErrorKind.NETWORK,
                errorMessage = "Still offline — item stays saved. Retry when back online.",
                retryActionLabel = "Retry now",
            )
            return false
        }

        repository.markStatus(
            id = clipId,
            status = if (hasMetadata) ClipIntakeStatus.DOWNLOADING else ClipIntakeStatus.QUEUED,
        )
        // Explicit user tap retries over the active connection without blocking behind unmetered-only waits.
        workScheduler.enqueueIntake(clipId, wifiOnly = false)
        return true
    }

    /** Executes metadata-first extraction + small MP4 download for one clip; never deletes metadata on download error. */
    suspend fun processClip(clipId: String): Boolean {
        val initial = repository.findEntityById(clipId) ?: return true
        val cookies = preferences.readCookiesForRequest()

        val afterMeta: ClipEntity = if (!initial.hasSavedMetadata()) {
            repository.markStatus(clipId, ClipIntakeStatus.FETCHING_METADATA)
            val metaResult = runWithAutoUpdateFallback {
                downloader.fetchMetadata(initial.normalizedUrl, cookies)
            }
            val metadata = metaResult.getOrElse { err ->
                preferences.consecutiveDownloadFailures += 1
                val info = classifyDownloadError(err.message, networkStatus.isOnline())
                repository.markStatus(
                    id = clipId,
                    status = ClipIntakeStatus.FAILED,
                    errorKind = info.kind,
                    errorMessage = info.message,
                    retryActionLabel = info.retryActionLabel,
                )
                return false
            }

            val thumbPath = downloader.saveSmallThumbnail(metadata.thumbnailUrl, initial.canonicalId)
            repository.saveMetadata(
                id = clipId,
                metadata = metadata,
                thumbnailPath = thumbPath,
                statusAfterMetadata = ClipIntakeStatus.DOWNLOADING,
            )
            repository.findEntityById(clipId) ?: return true
        } else {
            initial
        }

        if (!networkStatus.isOnline()) {
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.METADATA_ONLY,
                errorKind = DownloadErrorKind.NETWORK,
                errorMessage = "Metadata saved locally, but device went offline before video download.",
                retryActionLabel = "Retry now",
            )
            return false
        }

        repository.markStatus(clipId, ClipIntakeStatus.DOWNLOADING)
        val downloadResult = runWithAutoUpdateFallback {
            downloader.downloadSmallMp4(afterMeta.normalizedUrl, afterMeta.canonicalId, cookies)
        }
        val media = downloadResult.getOrElse { err ->
            preferences.consecutiveDownloadFailures += 1
            val info = classifyDownloadError(err.message, networkStatus.isOnline())
            repository.markStatus(
                id = clipId,
                status = ClipIntakeStatus.METADATA_ONLY,
                errorKind = info.kind,
                errorMessage = info.message,
                retryActionLabel = info.retryActionLabel,
            )
            return false
        }

        preferences.consecutiveDownloadFailures = 0
        repository.saveDownloadReady(clipId, media)
        return true
    }

    suspend fun refreshDownloaderVersion(): String? {
        val version = downloader.currentVersion()
        if (!version.isNullOrBlank()) {
            preferences.recordDownloaderStatus(version, preferences.lastYtdlpUpdateCheckMs.value)
        }
        return version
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
            }
            is DownloaderUpdateResult.AlreadyUpToDate -> {
                preferences.recordDownloaderStatus(result.version, now)
            }
            is DownloaderUpdateResult.Failed -> Unit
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
            val shouldTryAutoUpdate = networkStatus.isOnline() && (
                preferences.consecutiveDownloadFailures + 1 >= AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD ||
                    weeklyStale
                )
            if (shouldTryAutoUpdate) {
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

    private fun ClipEntity.hasSavedMetadata(): Boolean =
        !caption.isNullOrBlank() || uploader != null || durationSec != null || thumbnailPath != null || uploadDate != null
}
