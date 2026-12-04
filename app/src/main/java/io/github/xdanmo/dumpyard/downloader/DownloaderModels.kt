package io.github.xdanmo.dumpyard.downloader

import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import java.util.Locale

data class TempVideoDownload(
    val filePath: String,
    val hasAudioTrack: Boolean,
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

/** Classifies yt-dlp and transport errors into clear actions without hiding auth/format issues as private. */
fun classifyDownloadError(rawError: String?, isOnline: Boolean): DownloadFailureInfo {
    val msg = AppDiagnostics.scrub(rawError.orEmpty())
    val lower = msg.lowercase(Locale.US)
    val brief = msg.lineSequence()
        .lastOrNull { it.isNotBlank() }
        ?.trim()
        ?.take(140)
        ?.takeIf { it.isNotEmpty() }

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
            message = "No connection or request timed out. Source link stays saved — retry once online.",
            retryActionLabel = "Retry now",
        )
        "no audio track" in lower ||
            "requested format is not available" in lower ||
            "no video formats found" in lower ||
            "only images are available" in lower ||
            "unsupported url" in lower ||
            "there is no video in this post" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.UNSUPPORTED,
            message = when {
                "no audio track" in lower -> "Downloaded video stream had no audio track. Tap Retry."
                "there is no video in this post" in lower -> "This Instagram post has no video."
                else -> withDetail("No compatible video+audio stream found for this link.", brief)
            },
            retryActionLabel = "Retry now",
        )
        "does not pass filter" in lower ||
            "larger than max-filesize" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.UNSUPPORTED,
            message = "This video is longer than 15 minutes (or larger than 150 MB).",
            retryActionLabel = "Retry now",
        )
        "unable to extract" in lower ||
            "extractor error" in lower ||
            "please report this issue" in lower ||
            "yt-dlp -u" in lower ||
            "unable to download json metadata" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.EXTRACTOR_OUTDATED,
            message = withDetail("Downloader extractor looks outdated. Update yt-dlp in Settings or retry.", brief),
            retryActionLabel = "Retry after update",
        )
        "login required" in lower ||
            "use --cookies" in lower ||
            "requested content is not available" in lower ||
            "confirm you’re not a bot" in lower ||
            "confirm you're not a bot" in lower ||
            "sign in to confirm" in lower ||
            "authentication required" in lower ||
            "empty media response" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.LOGIN_REQUIRED,
            message = withDetail(
                "Platform blocked anonymous access or requested login. Try another network or add secondary-account cookies in Settings.",
                brief,
            ),
            retryActionLabel = "Retry later",
        )
        "too many requests" in lower ||
            "http error 429" in lower ||
            "rate limit" in lower ||
            "rate-limit" in lower ||
            "try again in a few minutes" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.RATE_LIMITED,
            message = withDetail("Rate-limited by platform. Switch network or retry in a few minutes.", brief),
            retryActionLabel = "Retry later",
        )
        "private video" in lower ||
            "this video is private" in lower ||
            "account is private" in lower ||
            "video unavailable" in lower ||
            "this content isn't available" in lower ||
            "has been removed" in lower ||
            "does not exist" in lower ||
            "http error 404" in lower ||
            "copyright" in lower ||
            "this story is unavailable" in lower -> DownloadFailureInfo(
            kind = DownloadErrorKind.REMOVED_OR_PRIVATE,
            message = withDetail("Video looks private or removed.", brief),
            retryActionLabel = "Check link",
        )
        else -> DownloadFailureInfo(
            kind = DownloadErrorKind.UNKNOWN,
            message = brief?.let { "Download issue: $it" }
                ?: "Download interrupted before finishing. You can safely retry.",
            retryActionLabel = "Retry now",
        )
    }
}

private fun withDetail(summary: String, detail: String?): String =
    if (detail.isNullOrBlank()) summary else "$summary ($detail)"
