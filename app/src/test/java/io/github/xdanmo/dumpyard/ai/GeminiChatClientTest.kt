package io.github.xdanmo.dumpyard.ai

import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.SavedClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiChatClientTest {

    @Test
    fun `buildChatPayload includes minimal grounded fields and parseChatReply filters hallucinated IDs`() {
        val clip = SavedClip(
            id = "youtube:abc123",
            canonicalId = "youtube:abc123",
            title = "Raycast Clipboard",
            snippet = "Quickly searches copied items.",
            mentions = listOf("Raycast (app) — Clipboard history"),
            tags = listOf("productivity"),
            kind = ClipKind.Short,
            timeLabel = "today",
            sourceUrl = "https://www.youtube.com/shorts/abc123",
        )

        val payload = buildChatPayload(
            question = "clipboard app?",
            retrievedClips = listOf(clip),
            historySummary = "Q: hi\nA: hello",
        )
        assertTrue(payload.contains("Raycast (app)"))
        assertTrue(payload.contains("https://www.youtube.com/shorts/abc123"))
        assertTrue(payload.contains("Recent conversation:"))
        assertFalse(payload.contains("action_items"))

        val reply = parseChatReply(
            responseBody = """{"candidates":[{"content":{"parts":[{"text":"```json\n{\"answer\":\"Use Raycast.\",\"cited_clip_ids\":[\"youtube:abc123\",\"invented:999\",\"youtube:abc123\"],\"follow_ups\":[\"Show link\",\"Tag?\",\"More?\",\"Extra4\"]}\n```"}]}}]}""",
            validIds = setOf("youtube:abc123"),
        )
        assertNotNull(reply)
        assertEquals("Use Raycast.", reply!!.answer)
        assertEquals(listOf("youtube:abc123"), reply.citedClipIds)
        assertEquals(listOf("Show link", "Tag?", "More?"), reply.followUpSuggestions)

        assertNull(
            parseChatReply(
                responseBody = """{"candidates":[{"content":{"parts":[{"text":"{\"answer\":\"   \",\"cited_clip_ids\":[],\"follow_ups\":[]}"}]}}]}""",
                validIds = setOf("youtube:abc123"),
            ),
        )
    }
}
