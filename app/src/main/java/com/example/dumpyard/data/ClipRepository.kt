package com.example.dumpyard.data

import com.example.dumpyard.downloader.MediaDownloadResult
import com.example.dumpyard.downloader.VideoMetadata
import com.example.dumpyard.library.PREVIEW_LIBRARY_CLIPS
import com.example.dumpyard.library.SavedClip
import com.example.dumpyard.settings.AppPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import java.io.File

/** Room-backed local clip store; guarantees saves survive process restarts and download failures. */
class ClipRepository(
    private val dao: ClipDao,
    private val preferences: AppPreferences,
) {
    val clipsFlow: Flow<List<SavedClip>> = dao.observeAll()
        .onStart { ensurePreviewSamplesSeeded() }
        .map { rows -> rows.map(ClipEntity::toSavedClip) }

    suspend fun ensurePreviewSamplesSeeded() {
        if (preferences.samplesSeeded) return
        if (dao.countAll() == 0) {
            val baseTime = System.currentTimeMillis() - 10_000_000L
            dao.insertAllIgnore(
                PREVIEW_LIBRARY_CLIPS.mapIndexed { idx, clip ->
                    clip.toEntity().copy(
                        canonicalId = "sample:${clip.id}",
                        intakeStatus = if (clip.isAnalyzing) ClipIntakeStatus.QUEUED.name else ClipIntakeStatus.SAMPLE.name,
                        createdAtMs = baseTime - idx * 60_000L,
                        updatedAtMs = baseTime,
                        uploadDate = clip.timeLabel,
                        isSample = true,
                    )
                },
            )
        }
        preferences.markSamplesSeeded()
    }

    suspend fun findByCanonicalId(canonicalId: String): SavedClip? =
        dao.findByCanonicalId(canonicalId)?.toSavedClip()

    suspend fun findEntityById(id: String): ClipEntity? = dao.findById(id)

    suspend fun insertNewSave(entity: ClipEntity): Boolean = dao.insert(entity) != -1L

    suspend fun restoreClip(clip: SavedClip) {
        val existing = dao.findByCanonicalId(clip.canonicalId)
        if (existing == null) {
            dao.insert(clip.toEntity().copy(createdAtMs = System.currentTimeMillis(), updatedAtMs = System.currentTimeMillis()))
        }
    }

    suspend fun removeClip(clip: SavedClip): Boolean {
        val row = dao.findById(clip.id)
        val deleted = dao.deleteById(clip.id) > 0
        if (deleted && row != null) {
            row.mediaPath?.let { runCatching { File(it).delete() } }
            row.thumbnailPath?.let { runCatching { File(it).delete() } }
        }
        return deleted
    }

    suspend fun markStatus(
        id: String,
        status: ClipIntakeStatus,
        errorKind: DownloadErrorKind? = null,
        errorMessage: String? = null,
        retryActionLabel: String? = null,
    ) {
        val existing = dao.findById(id) ?: return
        dao.upsert(
            existing.copy(
                intakeStatus = status.name,
                updatedAtMs = System.currentTimeMillis(),
                errorKind = errorKind?.name,
                errorMessage = errorMessage,
                retryActionLabel = retryActionLabel,
            ),
        )
    }

    suspend fun saveMetadata(
        id: String,
        metadata: VideoMetadata,
        thumbnailPath: String?,
        statusAfterMetadata: ClipIntakeStatus = ClipIntakeStatus.DOWNLOADING,
    ) {
        val existing = dao.findById(id) ?: return
        dao.upsert(
            existing.copy(
                title = metadata.title.ifBlank { existing.title },
                caption = metadata.caption,
                uploader = metadata.uploader,
                hashtagsJson = encodeStringList(metadata.hashtags),
                durationSec = metadata.durationSec,
                uploadDate = metadata.uploadDate,
                thumbnailUrl = metadata.thumbnailUrl,
                thumbnailPath = thumbnailPath ?: existing.thumbnailPath,
                intakeStatus = statusAfterMetadata.name,
                updatedAtMs = System.currentTimeMillis(),
                errorKind = null,
                errorMessage = null,
                retryActionLabel = null,
            ),
        )
    }

    suspend fun saveDownloadReady(id: String, download: MediaDownloadResult) {
        val existing = dao.findById(id) ?: return
        dao.upsert(
            existing.copy(
                mediaPath = download.filePath,
                mediaBytes = download.byteCount,
                intakeStatus = ClipIntakeStatus.READY.name,
                updatedAtMs = System.currentTimeMillis(),
                errorKind = null,
                errorMessage = null,
                retryActionLabel = null,
            ),
        )
    }
}
