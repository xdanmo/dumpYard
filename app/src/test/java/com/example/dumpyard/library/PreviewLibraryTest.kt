package com.example.dumpyard.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewLibraryTest {
    @Test
    fun `parseClipLink accepts instagram reels and youtube shorts`() {
        val ig = parseClipLink("instagram.com/reel/Cx2k9")
        assertTrue(ig is ClipLinkStatus.Ready)
        assertEquals(ClipKind.Reel, (ig as ClipLinkStatus.Ready).kind)

        val yt = parseClipLink("https://www.youtube.com/shorts/abcDEF123")
        assertTrue(yt is ClipLinkStatus.Ready)
        assertEquals(ClipKind.Short, (yt as ClipLinkStatus.Ready).kind)
    }

    @Test
    fun `parseClipLink rejects non-reel links cleanly`() {
        assertEquals(ClipLinkStatus.Empty, parseClipLink("   "))
        assertTrue(parseClipLink("https://example.com/post/1") is ClipLinkStatus.Unsupported)
    }

    @Test
    fun `searchClips matches title, summary without mid-word slice, and tools`() {
        val matches = searchClips(PREVIEW_LIBRARY_CLIPS, "background remo")
        assertEquals(2, matches.size)
        assertTrue(matches[0].matchedInTitle)
        assertEquals("Title match", matches[0].subline)
        assertTrue(!matches[1].matchedInTitle)
        assertTrue(matches[1].subline.startsWith("Summary:"))

        val toolMatches = searchClips(PREVIEW_LIBRARY_CLIPS, "Smartlead")
        assertEquals(1, toolMatches.size)
        assertEquals("Tool: Smartlead", toolMatches[0].subline)
    }

    @Test
    fun `answerFromLibrary stays grounded to saved clips`() {
        val (reply, source) = answerFromLibrary(PREVIEW_LIBRARY_CLIPS, "photo backgrounds")
        assertEquals("bg-remover", source?.id)
        assertTrue(reply.contains("background", ignoreCase = true))

        val (missingReply, missingSource) = answerFromLibrary(PREVIEW_LIBRARY_CLIPS, "quantum physics")
        assertEquals(null, missingSource)
        assertTrue(missingReply.contains("No saved clip matched"))
    }
}
