package com.example.dumpyard.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewLibraryTest {
    @Test
    fun `parseClipLink accepts instagram reels and youtube shorts and rejects spoofs`() {
        val ig = parseClipLink("instagram.com/reel/Cx2k9")
        assertTrue(ig is ClipLinkStatus.Ready)
        assertEquals(ClipKind.Reel, (ig as ClipLinkStatus.Ready).kind)

        val igMobileWithQuery = parseClipLink("https://m.instagram.com/reels/AbC_123/?igsh=xyz")
        assertTrue(igMobileWithQuery is ClipLinkStatus.Ready)

        val yt = parseClipLink("https://www.youtube.com/shorts/abcDEF123?feature=share")
        assertTrue(yt is ClipLinkStatus.Ready)
        assertEquals(ClipKind.Short, (yt as ClipLinkStatus.Ready).kind)

        val ytShortHost = parseClipLink("https://youtu.be/abcDEF123")
        assertTrue(ytShortHost is ClipLinkStatus.Ready)

        assertEquals(ClipLinkStatus.Empty, parseClipLink("   "))
        assertTrue(parseClipLink("https://evil.example/?next=https://instagram.com/reel/Cx2k9") is ClipLinkStatus.Unsupported)
        assertTrue(parseClipLink("https://instagram.com/reel/") is ClipLinkStatus.Unsupported)
        assertTrue(parseClipLink("https://instagram.com/reel/Cx2k9 extra") is ClipLinkStatus.Unsupported)
    }

    @Test
    fun `searchClips matches title, summary without mid-word slice, and tools`() {
        val all = searchClips(PREVIEW_LIBRARY_CLIPS, "")
        assertEquals(PREVIEW_LIBRARY_CLIPS.count { !it.isAnalyzing }, all.size)

        val matches = searchClips(PREVIEW_LIBRARY_CLIPS, "background remo")
        assertEquals(2, matches.size)
        assertTrue(matches[0].matchedInTitle)
        assertEquals("Title match", matches[0].subline)
        assertFalse(matches[1].matchedInTitle)
        assertTrue(matches[1].subline.startsWith("Summary:"))

        val toolMatches = searchClips(PREVIEW_LIBRARY_CLIPS, "Smartlead")
        assertEquals(1, toolMatches.size)
        assertEquals("Tool: Smartlead", toolMatches[0].subline)
    }

    @Test
    fun `answerFromLibrary resolves initial matches and context follow-ups`() {
        val (reply, source) = answerFromLibrary(PREVIEW_LIBRARY_CLIPS, "photo backgrounds")
        assertEquals("bg-remover", source?.id)
        assertTrue(reply.contains("background", ignoreCase = true))

        val (linkReply, linkSource) = answerFromLibrary(PREVIEW_LIBRARY_CLIPS, "Show the link", contextClip = source)
        assertNotNull(linkSource)
        assertEquals("bg-remover", linkSource?.id)
        assertTrue(linkReply.contains("Caption link"))

        val (altReply, altSource) = answerFromLibrary(PREVIEW_LIBRARY_CLIPS, "Alternatives", contextClip = source)
        assertEquals("bg-remover", altSource?.id)
        assertTrue(altReply.contains("PhotoRoom"))

        val (missingReply, missingSource) = answerFromLibrary(PREVIEW_LIBRARY_CLIPS, "quantum physics")
        assertNull(missingSource)
        assertTrue(missingReply.contains("No saved clip matched"))
    }
}
