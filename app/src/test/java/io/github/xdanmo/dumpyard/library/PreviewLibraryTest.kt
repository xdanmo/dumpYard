package io.github.xdanmo.dumpyard.library

import io.github.xdanmo.dumpyard.ai.ChatHistoryMessage
import io.github.xdanmo.dumpyard.intake.ClipPlatform
import io.github.xdanmo.dumpyard.intake.extractShareUrl
import io.github.xdanmo.dumpyard.search.AskAnswerResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewLibraryTest {
    @Test
    fun `parseClipLink accepts instagram reels, youtube shorts, and youtube videos while rejecting unsupported types`() {
        val ig = parseClipLink("instagram.com/reel/Cx2k9") as ClipLinkStatus.Ready
        assertEquals(ClipPlatform.INSTAGRAM, ig.platform)
        assertEquals(ClipKind.Reel, ig.kind)
        assertEquals("instagram:Cx2k9", ig.canonicalId)
        assertEquals("https://www.instagram.com/reel/Cx2k9/", ig.normalizedUrl)

        val igMobileShare = parseClipLink("https://m.instagram.com/share/reel/Cx2k9/?igsh=xyz") as ClipLinkStatus.Ready
        assertEquals(ig.canonicalId, igMobileShare.canonicalId)

        val igProfileReel = parseClipLink("https://www.instagram.com/nasa/reel/Cx2k9/?igsh=abc") as ClipLinkStatus.Ready
        assertEquals(ig.canonicalId, igProfileReel.canonicalId)

        val igShareToken = parseClipLink("https://www.instagram.com/share/Token1234/") as ClipLinkStatus.Ready
        assertEquals("instagram:share_Token1234", igShareToken.canonicalId)
        assertEquals("https://www.instagram.com/share/Token1234/", igShareToken.normalizedUrl)

        val ytShort = parseClipLink("https://www.youtube.com/shorts/abcDEF12345?feature=share") as ClipLinkStatus.Ready
        val ytWatch = parseClipLink("https://m.youtube.com/watch?si=abc&v=abcDEF12345") as ClipLinkStatus.Ready
        val ytShortHost = parseClipLink("https://youtu.be/abcDEF12345?t=5") as ClipLinkStatus.Ready
        assertEquals(ClipKind.Short, ytShort.kind)
        assertEquals(ClipKind.Video, ytWatch.kind)
        assertEquals(ClipKind.Video, ytShortHost.kind)
        assertEquals("youtube:abcDEF12345", ytShort.canonicalId)
        assertEquals(ytShort.canonicalId, ytWatch.canonicalId)
        assertEquals(ytShort.canonicalId, ytShortHost.canonicalId)

        assertEquals(ClipLinkStatus.Empty, parseClipLink("   "))
        assertTrue(parseClipLink("https://evil.example/?next=https://instagram.com/reel/Cx2k9") is ClipLinkStatus.Unsupported)
        assertTrue(parseClipLink("https://instagram.com/reel/") is ClipLinkStatus.Unsupported)
        assertTrue(parseClipLink("https://instagram.com/reel/Cx2k9 extra") is ClipLinkStatus.Unsupported)

        val post = parseClipLink("https://www.instagram.com/p/C9abc123/") as ClipLinkStatus.Ready
        assertEquals("instagram:C9abc123", post.canonicalId)
        assertEquals("https://www.instagram.com/p/C9abc123/", post.normalizedUrl)

        val story = parseClipLink("https://www.instagram.com/stories/user/12345/") as ClipLinkStatus.Unsupported
        assertTrue(story.reason.contains("Stories", ignoreCase = true))

        val profile = parseClipLink("https://www.instagram.com/nasa/") as ClipLinkStatus.Unsupported
        assertTrue(profile.reason.contains("profiles", ignoreCase = true))

        assertTrue(parseClipLink("https://www.instagram.com/reels/audio/123456789/") is ClipLinkStatus.Unsupported)

        val playlist = parseClipLink("https://www.youtube.com/playlist?list=PL12345") as ClipLinkStatus.Unsupported
        assertTrue(playlist.reason.contains("playlists", ignoreCase = true))
    }

    @Test
    fun `extractShareUrl pulls url out of share sheet prose`() {
        val raw = "Check out this tip! https://www.instagram.com/reel/AbC_987/?igsh=xyz #ai"
        assertEquals("https://www.instagram.com/reel/AbC_987/?igsh=xyz", extractShareUrl(raw))

        val wrapped = "Watch this (https://www.youtube.com/shorts/abcDEF12345?si=1)!"
        assertEquals("https://www.youtube.com/shorts/abcDEF12345?si=1", extractShareUrl(wrapped))
    }

    @Test
    fun `searchClips matches title, summary without mid-word slice, mentioned items, and tags`() {
        val all = searchClips(TEST_PREVIEW_CLIPS, "")
        assertEquals(TEST_PREVIEW_CLIPS.count { !it.isAnalyzing }, all.size)

        val matches = searchClips(TEST_PREVIEW_CLIPS, "background remo")
        assertEquals(2, matches.size)
        assertTrue(matches[0].matchedInTitle)
        assertEquals("Title match", matches[0].subline)
        assertFalse(matches[1].matchedInTitle)
        assertTrue(matches[1].subline.startsWith("Summary:"))

        val mentionMatches = searchClips(TEST_PREVIEW_CLIPS, "Smartlead")
        assertEquals(1, mentionMatches.size)
        assertTrue(mentionMatches[0].subline.startsWith("Mentioned: Smartlead"))
    }

    @Test
    fun `answerFromLibrary resolves initial matches, short terms, punctuation, and follow-ups`() {
        val (reply, source) = answerFromLibrary(TEST_PREVIEW_CLIPS, "photo backgrounds?")
        assertEquals("bg-remover", source?.id)
        assertTrue(reply.contains("background", ignoreCase = true))

        val (linkReply, linkSource) = answerFromLibrary(TEST_PREVIEW_CLIPS, "Show the link", contextClips = listOfNotNull(source))
        assertNotNull(linkSource)
        assertEquals("bg-remover", linkSource?.id)
        assertEquals("https://www.instagram.com/reel/SampleBgCut1/", linkReply)

        val (followReply, followSource) = answerFromLibrary(TEST_PREVIEW_CLIPS, "what is in that?", contextClips = listOfNotNull(source))
        assertEquals("bg-remover", followSource?.id)
        assertTrue(followReply.contains("remove.bg", ignoreCase = true))

        val shortTermClips = listOf(
            SavedClip("tango-1", title = "Tango podcast", snippet = "Dance rhythm", kind = ClipKind.Short, timeLabel = "today"),
            SavedClip("go-1", title = "Go concurrency patterns", snippet = "Channel select tips", kind = ClipKind.Short, timeLabel = "today"),
        )
        val (_, goSource) = answerFromLibrary(shortTermClips, "Go?")
        assertEquals("go-1", goSource?.id)

        val (_, tangoSource) = answerFromLibrary(listOf(shortTermClips.first()), "Go?")
        assertNull(tangoSource)

        val (missingReply, missingSource) = answerFromLibrary(TEST_PREVIEW_CLIPS, "quantum physics")
        assertNull(missingSource)
        assertTrue(missingReply.contains("No saved clip matched"))

        // Unmatched named topic in a follow-up must not return previous clip's link.
        val (wrongTopicReply, wrongTopicSource) = answerFromLibrary(
            TEST_PREVIEW_CLIPS,
            "give me the link for raycast",
            contextClips = listOfNotNull(source),
        )
        assertNull(wrongTopicSource)
        assertTrue(wrongTopicReply.contains("No saved clip matched"))
    }

    @Test
    fun `AskSessionController keeps turns across repeated initial prompts and forwards multi-clip context`(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val seenHistories = mutableListOf<List<ChatHistoryMessage>>()
        val seenContextIds = mutableListOf<List<String>>()
        val controller = AskSessionController(scope) { _, question, history, contextClips, onDelta ->
            seenHistories += history
            seenContextIds += contextClips.map { it.id }
            onDelta("Streaming $question")
            if (question == "slow stream") {
                delay(5_000)
            }
            AskAnswerResult(
                answer = "Answer: $question",
                citedClips = if (history.isEmpty()) TEST_PREVIEW_CLIPS.filter { !it.isAnalyzing }.take(2) else emptyList(),
                suggestions = emptyList(),
                usedGemini = true,
            )
        }
        val clips = TEST_PREVIEW_CLIPS.filter { !it.isAnalyzing }
        controller.submitInitialIfNeeded("first prompt", clips)
        delay(20)
        // Simulates rotation re-running LaunchedEffect(initialPrompt)
        controller.submitInitialIfNeeded("first prompt", clips)
        delay(20)
        assertEquals(1, controller.state.value.turns.size)

        controller.submit("compare both", clips)
        delay(20)
        assertEquals(2, controller.state.value.turns.size)
        assertEquals(listOf(ChatHistoryMessage("first prompt", "Answer: first prompt")), seenHistories[1])
        assertEquals(clips.take(2).map { it.id }, seenContextIds[1])

        // Turn 2 had 0 citations, so Turn 3 must still inherit Turn 1's non-empty cited clips.
        controller.submit("third turn", clips)
        delay(20)
        assertEquals(clips.take(2).map { it.id }, seenContextIds[2])

        // cancelActive stops streaming and keeps partial output.
        controller.submit("slow stream", clips)
        assertTrue(controller.state.value.isThinking)
        controller.cancelActive()
        assertFalse(controller.state.value.isThinking)
        assertTrue(controller.state.value.turns.last().answer.contains("(Stopped)"))

        controller.reset()
        assertTrue(controller.state.value.turns.isEmpty())
        scope.cancel()
    }
}
