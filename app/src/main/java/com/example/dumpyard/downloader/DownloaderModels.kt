package com.example.dumpyard.downloader

import com.example.dumpyard.data.DownloadErrorKind
import java.util.Locale

data class VideoMetadata(
    val title: String,
    val caption: String?,
    val uploader: String?,
    val hashtags: List<String>,
    val durationSec: Int?,
    val uploadDate: String?,
    val thumbnailUrl: String?,
)

data class MediaDownloadResult(
    val filePath: String,
    val byteCount: Long,
)

sealed interface DownloaderUpdateResult {
    data class Updated(val version: String?) : DownloaderUpdateResult
    data class AlreadyUpToDate(val version: String?) : DownloaderUpdateResult
    data class Failed(val message: String) : DownloaderUpdateResult
}

data class DownloadFailureInfo(
    val kind: DownloadErrorKind,
    val message: String,
    val retryActionLabel: String,
)

private val HASHTAG_REGEX = Regex("""#([A-Za-z0-9_]{2,40})""")

/** Collects normalized lowercase hashtags from metadata tags plus inline caption hashtags. */
fun extractHashtags(caption: String?, rawTags: List<String>?): List<String> {
    val fromTags = rawTags.orEmpty().mapNotNull { normalizeTag(it) }
    val fromCaption = caption.orEmpty().let { body ->
        HASHTAG_REGEX.findAll(body).mapNotNull { normalizeTag(it.groupValues[1]) }.toList()
    }
    return (fromTags + fromCaption).distinct().take(16)
}

private fun normalizeTag(raw: String): String? {
    val clean = raw.trim().trimStart('#').lowercase(Locale.US)
    return clean.takeIf { it.length >= 2 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' } }
}

/** Classifies yt-dlp and transport errors into human-readable next steps without exposing secrets. */
fun classifyDownloadError(rawError: String?, isOnline: Boolean): DownloadFailureInfo {
    val msg = rawError.orEmpty()
    val lower = msg.lowercase(Locale.US)

    return when {
        !isOnline ||
            "network is unreachable" in lower ||
            "failed to resolve" in lower ||
            "unable to resolve host" in lower ||
            "timed out" in lower ||
            "connection reset" in lower ||
            "connection refused" in lower ||
            "temporary failure in name resolution" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.NETWORK,
            message = "No connection or platform request timed out. Item stays saved — retry once online.",
            retryActionLabel = "Retry now",
        )
        "too many requests" in lower ||
            "http error 429" in lower ||
            "rate limit" in lower ||
            "rate-limit" in lower ||
            "try again in a few minutes" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.RATE_LIMITED,
            message = "Rate-limited by platform. Keep this save and retry in a few minutes.",
            retryActionLabel = "Retry later",
        )
        "login required" in lower ||
            "use --cookies" in lower ||
            "confirm you’re not a bot" in lower ||
            "confirm you're not a bot" in lower ||
            "sign in to confirm" in lower ||
            "authentication required" in lower ||
            "empty media response" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.LOGIN_REQUIRED,
            message = "Platform requested login verification. Try again later or add secondary-account cookies in Settings.",
            retryActionLabel = "Retry later",
        )
        "private video" in lower ||
            "this video is private" in lower ||
            "video unavailable" in lower ||
            "has been removed" in lower ||
            "does not exist" in lower ||
            "not available" in lower ||
            "http error 404" in lower ||
            "copyright" in lower ||
            "this story is unavailable" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.REMOVED_OR_PRIVATE,
            message = "Video looks private, removed, or unavailable without account access.",
            retryActionLabel = "Check link",
        )
        "unsupported url" in lower ||
            "no video formats found" in lower ||
            "only images are available" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.UNSUPPORTED,
            message = "This post or link format has no downloadable reel/short stream.",
            retryActionLabel = "Check link",
        )
        else -> {
            val brief = msg.lineSequence().lastOrNull { it.isNotBlank() }?.take(140)
            DownloadFailureInfo(
                kind = DownloadErrorKind.UNKNOWN,
                message = brief?.let { "Download issue: $it" }
                    ?: "Download interrupted before finishing. You can safely retry.",
                retryActionLabel = "Retry now",
            )
        }
    }
}

fun formatDurationLabel(seconds: Int?): String? {
    if (seconds == null || seconds <= 0) return null
    val mins = seconds / 60
    val secs = seconds % 60
    return if (mins >= 60) {
        String.format(Locale.US, "%d:%02d:%02d", mins / 60, mins % 60, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

fun formatUploadDate(rawYyyymmdd: String?): String? {
    val clean = rawYyyymmdd?.trim().orEmpty()
    if (clean.length != 8 || !clean.all(Char::isDigit)) return rawYyyymmdd?.takeIf { it.isNotBlank() }
    val year = clean.substring(0, 4)
    val month = when (clean.substring(4, 6)) {
        "01" -> "Jan"
        "02" -> "Feb"
        "03" -> "Mar"
        "04" -> "Apr"
        "05" -> "May"
        "06" -> "Jun"
        "07" -> "Jul"
        "08" -> "Aug"
        "09" -> "Sep"
        "10" -> "Oct"
        "11" -> "Nov"
        "12" -> "Dec"
        else -> return rawYyyymmdd
    }
    val day = clean.substring(6, 8).toIntOrNull() ?: return rawYyyymmdd
    return "$month $day, $year"
}
