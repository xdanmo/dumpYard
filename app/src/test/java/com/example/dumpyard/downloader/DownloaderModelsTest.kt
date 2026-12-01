package com.example.dumpyard.downloader

import com.example.dumpyard.data.DownloadErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloaderModelsTest {

    @Test
    fun `classifyDownloadError handles offline, auth, rate limit, private, unsupported, and unknown`() {
        val offline = classifyDownloadError("Unable to resolve host", isOnline = false)
        assertEquals(DownloadErrorKind.NETWORK, offline.kind)
        assertEquals("Retry now", offline.retryActionLabel)

        val timeout = classifyDownloadError("ERROR: timed out reading webpage", isOnline = true)
        assertEquals(DownloadErrorKind.NETWORK, timeout.kind)

        val login = classifyDownloadError("ERROR: Instagram sent an empty media response. Login required, use --cookies", isOnline = true)
        assertEquals(DownloadErrorKind.LOGIN_REQUIRED, login.kind)
        assertTrue(login.message.contains("secondary-account cookies", ignoreCase = true))

        val rateLimit = classifyDownloadError("HTTP Error 429: Too Many Requests", isOnline = true)
        assertEquals(DownloadErrorKind.RATE_LIMITED, rateLimit.kind)
        assertEquals("Retry later", rateLimit.retryActionLabel)

        val removed = classifyDownloadError("ERROR: Video unavailable. This video is private", isOnline = true)
        assertEquals(DownloadErrorKind.REMOVED_OR_PRIVATE, removed.kind)
        assertEquals("Check link", removed.retryActionLabel)

        val unsupported = classifyDownloadError("ERROR: Unsupported URL https://example.com", isOnline = true)
        assertEquals(DownloadErrorKind.UNSUPPORTED, unsupported.kind)

        val unknown = classifyDownloadError("Unexpected decoder exit 2", isOnline = true)
        assertEquals(DownloadErrorKind.UNKNOWN, unknown.kind)
        assertEquals("Retry now", unknown.retryActionLabel)
    }

    @Test
    fun `extractHashtags merges, normalizes, and deduplicates tags`() {
        val tags = extractHashtags(
            caption = "Great tip! #Productivity #AI_Tools and #ai_tools #a",
            rawTags = listOf("Productivity", "#Focus", "!!!"),
        )
        assertEquals(listOf("productivity", "focus", "ai_tools"), tags)
    }

    @Test
    fun `formatDurationLabel and formatUploadDate format readable values`() {
        assertNull(formatDurationLabel(null))
        assertNull(formatDurationLabel(0))
        assertEquals("0:45", formatDurationLabel(45))
        assertEquals("2:05", formatDurationLabel(125))
        assertEquals("1:01:05", formatDurationLabel(3665))
        assertEquals("Nov 20, 2025", formatUploadDate("20251120"))
    }
}
