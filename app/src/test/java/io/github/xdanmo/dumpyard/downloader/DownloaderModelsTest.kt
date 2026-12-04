package io.github.xdanmo.dumpyard.downloader

import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloaderModelsTest {

    @Test
    fun `classifyDownloadError handles format, IG anonymous block, rate limit, private, offline, and unknown`() {
        val offline = classifyDownloadError("Unable to resolve host", isOnline = false)
        assertEquals(DownloadErrorKind.NETWORK, offline.kind)
        assertEquals("Retry now", offline.retryActionLabel)

        val timeout = classifyDownloadError("ERROR: timed out reading webpage", isOnline = true)
        assertEquals(DownloadErrorKind.NETWORK, timeout.kind)

        // Format errors must NOT trigger REMOVED_OR_PRIVATE even though they say "not available"
        val formatUnavailable = classifyDownloadError(
            "ERROR: [Instagram] Cx2k9: Requested format is not available. Use --list-formats",
            isOnline = true,
        )
        assertEquals(DownloadErrorKind.UNSUPPORTED, formatUnavailable.kind)

        // Instagram anonymous block ("Requested content is not available...") must steer to Settings cookies
        val igAnonymousBlock = classifyDownloadError(
            "ERROR: [Instagram] Cx2k9: Requested content is not available, rate-limit reached or login required.",
            isOnline = true,
        )
        assertEquals(DownloadErrorKind.LOGIN_REQUIRED, igAnonymousBlock.kind)
        assertTrue(igAnonymousBlock.message.contains("secondary-account cookies", ignoreCase = true))

        val igContentBlockNoCookiesHint = classifyDownloadError(
            "ERROR: [Instagram] Cx2k9: Requested content is not available",
            isOnline = true,
        )
        assertEquals(DownloadErrorKind.LOGIN_REQUIRED, igContentBlockNoCookiesHint.kind)

        val pureRateLimit = classifyDownloadError("HTTP Error 429: Too Many Requests", isOnline = true)
        assertEquals(DownloadErrorKind.RATE_LIMITED, pureRateLimit.kind)
        assertEquals("Retry later", pureRateLimit.retryActionLabel)

        val removed = classifyDownloadError("ERROR: Video unavailable. This video is private", isOnline = true)
        assertEquals(DownloadErrorKind.REMOVED_OR_PRIVATE, removed.kind)
        assertEquals("Check link", removed.retryActionLabel)

        val noAudio = classifyDownloadError("Downloaded video has no audio track", isOnline = true)
        assertEquals(DownloadErrorKind.UNSUPPORTED, noAudio.kind)

        val unknown = classifyDownloadError("Unexpected decoder exit 2", isOnline = true)
        assertEquals(DownloadErrorKind.UNKNOWN, unknown.kind)
        assertEquals("Retry now", unknown.retryActionLabel)

        val extractor = classifyDownloadError("ERROR: Unable to extract video data; please report this issue", isOnline = true)
        assertEquals(DownloadErrorKind.EXTRACTOR_OUTDATED, extractor.kind)

        val oversized = classifyDownloadError("WARNING: File is larger than max-filesize (150M)", isOnline = true)
        assertEquals(DownloadErrorKind.UNSUPPORTED, oversized.kind)
        assertTrue(oversized.message.contains("15 minutes", ignoreCase = true))

        val tooLong = classifyDownloadError("WARNING: Video does not pass filter (duration <=? 900)", isOnline = true)
        assertEquals(DownloadErrorKind.UNSUPPORTED, tooLong.kind)
        assertTrue(tooLong.message.contains("15 minutes", ignoreCase = true))

        val genericMissingFile = classifyDownloadError("Download completed without producing a video file.", isOnline = true)
        assertEquals(DownloadErrorKind.UNKNOWN, genericMissingFile.kind)

        val igImagePost = classifyDownloadError("ERROR: [Instagram] Abc: There is no video in this post", isOnline = true)
        assertEquals(DownloadErrorKind.UNSUPPORTED, igImagePost.kind)

        val secretScrubbed = classifyDownloadError(
            "Unexpected error using https://example.com/v?token=secret999 and AIzaSyLeakKey1234567",
            isOnline = true,
        )
        assertFalse(secretScrubbed.message.contains("secret999"))
        assertFalse(secretScrubbed.message.contains("AIzaSyLeakKey1234567"))
    }
}
