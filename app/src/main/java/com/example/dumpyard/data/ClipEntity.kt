package com.example.dumpyard.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.dumpyard.intake.ClipPlatform
import com.example.dumpyard.library.ClipKind
import com.example.dumpyard.library.LibraryCategory
import com.example.dumpyard.library.SavedClip
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ClipIntakeStatus {
    QUEUED,
    FETCHING_METADATA,
    DOWNLOADING,
    METADATA_ONLY,
    READY,
    FAILED,
    SAMPLE,
}

enum class DownloadErrorKind {
    NETWORK,
    LOGIN_REQUIRED,
    RATE_LIMITED,
    REMOVED_OR_PRIVATE,
    UNSUPPORTED,
    UNKNOWN,
}

@Entity(
    tableName = "clips",
    indices = [Index(value = ["canonicalId"], unique = true)],
)
data class ClipEntity(
    @PrimaryKey val id: String,
    val canonicalId: String,
    val platform: String,
    val kind: String,
    val normalizedUrl: String,
    val rawSharedUrl: String,
    val intakeStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val title: String,
    val caption: String? = null,
    val uploader: String? = null,
    val hashtagsJson: String = "[]",
    val durationSec: Int? = null,
    val uploadDate: String? = null,
    val thumbnailUrl: String? = null,
    val thumbnailPath: String? = null,
    val mediaPath: String? = null,
    val mediaBytes: Long = 0L,
    val errorKind: String? = null,
    val errorMessage: String? = null,
    val retryActionLabel: String? = null,
    val categoryName: String? = null,
    val snippet: String? = null,
    val toolsJson: String = "[]",
    val actionItemsJson: String = "[]",
    val alternativesJson: String = "[]",
    val linkHint: String? = null,
    val isSample: Boolean = false,
)

fun ClipEntity.toSavedClip(): SavedClip {
    val parsedKind = runCatching { ClipKind.valueOf(kind) }.getOrDefault(ClipKind.Reel)
    val parsedStatus = runCatching { ClipIntakeStatus.valueOf(intakeStatus) }.getOrDefault(ClipIntakeStatus.QUEUED)
    val parsedCategory = categoryName?.let { name -> LibraryCategory.entries.firstOrNull { it.name == name } }
    val parsedErrorKind = errorKind?.let { name -> DownloadErrorKind.entries.firstOrNull { it.name == name } }
    val hashtags = decodeStringList(hashtagsJson)
    val tools = decodeStringList(toolsJson)
    val actionItems = decodeStringList(actionItemsJson)
    val alternatives = decodeStringList(alternativesJson)

    val effectiveSnippet = when {
        !snippet.isNullOrBlank() -> snippet
        !caption.isNullOrBlank() -> caption
        else -> null
    }
    val timeText = if (isSample && !linkHint.isNullOrBlank()) {
        // Keep seeded sample time style cleanly readable
        formatTimeLabel(parsedKind, createdAtMs, isSample = true, fallback = uploader)
    } else {
        formatTimeLabel(parsedKind, createdAtMs, isSample = isSample, fallback = uploader)
    }

    return SavedClip(
        id = id,
        canonicalId = canonicalId,
        title = title,
        snippet = effectiveSnippet,
        caption = caption,
        uploader = uploader,
        hashtags = hashtags,
        durationSec = durationSec,
        uploadDate = uploadDate,
        thumbnailPath = thumbnailPath,
        mediaPath = mediaPath,
        mediaBytes = mediaBytes,
        intakeStatus = parsedStatus,
        errorKind = parsedErrorKind,
        errorMessage = errorMessage,
        retryActionLabel = retryActionLabel,
        category = parsedCategory,
        kind = parsedKind,
        timeLabel = if (isSample && !snippet.isNullOrBlank() && linkHint == null && mediaPath == null && createdAtMs == 0L) {
            uploadDate ?: parsedKind.label
        } else {
            timeText
        },
        isAnalyzing = parsedStatus == ClipIntakeStatus.QUEUED ||
            parsedStatus == ClipIntakeStatus.FETCHING_METADATA ||
            parsedStatus == ClipIntakeStatus.DOWNLOADING,
        isSample = isSample,
        sourceUrl = normalizedUrl.ifBlank { null },
        linkHint = linkHint,
        tools = tools,
        actionItems = actionItems,
        alternatives = alternatives,
    )
}

fun SavedClip.toEntity(platformFallback: ClipPlatform = ClipPlatform.INSTAGRAM): ClipEntity {
    val platformName = when {
        sourceUrl?.contains("youtube", ignoreCase = true) == true ||
            sourceUrl?.contains("youtu.be", ignoreCase = true) == true -> ClipPlatform.YOUTUBE.name
        kind == ClipKind.Short || kind == ClipKind.Video -> ClipPlatform.YOUTUBE.name
        else -> platformFallback.name
    }
    return ClipEntity(
        id = id,
        canonicalId = canonicalId.ifBlank { "sample:$id" },
        platform = platformName,
        kind = kind.name,
        normalizedUrl = sourceUrl.orEmpty(),
        rawSharedUrl = sourceUrl.orEmpty(),
        intakeStatus = intakeStatus.name,
        createdAtMs = 0L,
        updatedAtMs = 0L,
        title = title,
        caption = caption,
        uploader = uploader,
        hashtagsJson = encodeStringList(hashtags),
        durationSec = durationSec,
        uploadDate = timeLabel,
        thumbnailPath = thumbnailPath,
        mediaPath = mediaPath,
        mediaBytes = mediaBytes,
        errorKind = errorKind?.name,
        errorMessage = errorMessage,
        retryActionLabel = retryActionLabel,
        categoryName = category?.name,
        snippet = snippet,
        toolsJson = encodeStringList(tools),
        actionItemsJson = encodeStringList(actionItems),
        alternativesJson = encodeStringList(alternatives),
        linkHint = linkHint,
        isSample = isSample,
    )
}

internal fun encodeStringList(items: List<String>): String = JSONArray(items).toString()

internal fun decodeStringList(json: String): List<String> = runCatching {
    val array = JSONArray(json)
    List(array.length()) { idx -> array.optString(idx) }.filter { it.isNotBlank() }
}.getOrDefault(emptyList())

private fun formatTimeLabel(kind: ClipKind, createdAtMs: Long, isSample: Boolean, fallback: String?): String {
    if (isSample && createdAtMs == 0L) return kind.label
    if (createdAtMs <= 0L) return kind.label
    val ageMs = System.currentTimeMillis() - createdAtMs
    val rel = when {
        ageMs < 60_000L -> "Just now"
        ageMs < 3_600_000L -> "${ageMs / 60_000L}m ago"
        ageMs < 86_400_000L -> "today"
        else -> SimpleDateFormat("MMM d", Locale.US).format(Date(createdAtMs))
    }
    val prefix = fallback?.takeIf { it.isNotBlank() } ?: kind.label
    return "$prefix · $rel"
}
