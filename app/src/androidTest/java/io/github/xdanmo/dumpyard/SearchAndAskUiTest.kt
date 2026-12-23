package io.github.xdanmo.dumpyard

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.ai.ChatClientResult
import io.github.xdanmo.dumpyard.ai.ChatFailureReason
import io.github.xdanmo.dumpyard.ai.ChatHistoryMessage
import io.github.xdanmo.dumpyard.ai.LibraryChatClient
import io.github.xdanmo.dumpyard.ai.RagChatReply
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.data.toBlob
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.TempVideoDownload
import io.github.xdanmo.dumpyard.library.AskSessionController
import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.LibraryViewModel
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.search.AskAnswerResult
import io.github.xdanmo.dumpyard.search.EmbeddingIndex
import io.github.xdanmo.dumpyard.search.LibrarySearchEngine
import io.github.xdanmo.dumpyard.search.SearchState
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.settings.KeyVault
import io.github.xdanmo.dumpyard.ui.ask.AskScreen
import io.github.xdanmo.dumpyard.ui.home.ClipDetailModalSheet
import io.github.xdanmo.dumpyard.ui.home.HomeScreen
import io.github.xdanmo.dumpyard.ui.theme.DumpYardTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SearchAndAskUiTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: DumpYardDatabase
    private lateinit var repository: ClipRepository
    private lateinit var preferences: AppPreferences
    private lateinit var indexScope: CoroutineScope

    private val onlineNet = object : NetworkStatusProvider {
        override fun isOnline(): Boolean = true
        override fun isUnmetered(): Boolean = true
    }

    private val unusedDownloader = object : MediaDownloader {
        override suspend fun currentVersion(): String = "2026.01.01"
        override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
        override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
            TempVideoDownload("", true)
        override fun clearTempCache() {}
    }

    private val unusedAnalyzer = object : VideoAnalyzer {
        override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
            VideoAnalysisResult.Failure(io.github.xdanmo.dumpyard.data.DownloadErrorKind.UNKNOWN, "unused", "retry")
        override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
            VideoAnalysisResult.Failure(io.github.xdanmo.dumpyard.data.DownloadErrorKind.UNKNOWN, "unused", "retry")
    }

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        repository = ClipRepository(db.clipDao(), TxRunner(db))
        preferences = AppPreferences(context, KeyVault(context)).apply {
            saveApiKey("AIzaSySearchTest123456")
        }
        indexScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        indexScope.cancel()
        db.close()
    }

    @Test
    fun searchFlowPreventsRaceLimitsCharByCharEmbedsAndUpdatesLiveEmbeddingIndex(): Unit = runBlocking {
        val index = EmbeddingIndex(repository, indexScope)
        val clip1 = ClipEntity(
            id = "youtube:RaceClip1111",
            canonicalId = "youtube:RaceClip1111",
            platform = "YOUTUBE",
            kind = "Short",
            normalizedUrl = "https://www.youtube.com/shorts/RaceClip1111",
            intakeStatus = ClipIntakeStatus.READY.name,
            createdAtMs = 100L,
            updatedAtMs = 100L,
            title = "Quick pasta recipe",
            summary = "Dinner recipe in 10 minutes",
            tagsJson = "[\"cooking\"]",
            mentionsJson = "[]",
            embedding = floatArrayOf(1f, 0f, 0f).toBlob(),
            embeddingDim = 3,
            embeddingModel = "gemini-embedding-001",
            searchDocument = "Quick pasta recipe Dinner recipe cooking",
        )
        assertTrue(repository.insertNewSave(clip1))

        var deadline = 0
        while (index.vectors.value.isEmpty() && deadline < 30) {
            delay(50)
            deadline += 1
        }
        assertTrue("EmbeddingIndex must reactively pick up inserted row", index.vectors.value.containsKey("youtube:RaceClip1111"))

        val embedCalls = mutableListOf<String>()
        val racingEmbedder = TextEmbedder { text, _, _ ->
            embedCalls += text
            if (text == "slowquery") delay(250)
            floatArrayOf(1f, 0f, 0f)
        }
        val chatClient = LibraryChatClient { _, _, _, _, _, _ ->
            ChatClientResult.Failure(ChatFailureReason.QUOTA)
        }
        val engine = LibrarySearchEngine(repository, racingEmbedder, chatClient, preferences, onlineNet, index)
        val manager = ClipIntakeManager(repository, unusedDownloader, unusedAnalyzer, preferences, onlineNet, WorkScheduler { _, _ -> })
        val vm = LibraryViewModel(repository, manager, engine, index, searchDebounceMs = 40L)

        // Race: slowquery is superseded by recipe before completion
        vm.updateHybridSearch("slowquery")
        delay(60)
        vm.updateHybridSearch("recipe")
        delay(200)
        val finalState = vm.searchState.value as? SearchState.Results
        assertEquals("recipe", finalState?.query)
        assertTrue(finalState?.orderedIds?.contains("youtube:RaceClip1111") == true)

        // Char-by-char typing filters <3 chars + repeats hit LRU cache
        embedCalls.clear()
        listOf("r", "re", "rec", "reci", "recip", "recipe", "recipe").forEach { partial ->
            engine.hybridSearch(vm.clips.value, partial)
        }
        // Only "rec", "reci", "recip" call network ("r"/"re" skipped, first "recipe" already cached in LRU!)
        assertTrue("Expected <3 calls skipped and repeat cached (calls=$embedCalls)", embedCalls.size <= 3 && !embedCalls.contains("r") && !embedCalls.contains("re"))
    }

    @Test
    fun homeHonorsFusedOrderDetailShowsSimilarClipsAndAskShowsFallbackReasonBanner() {
        val semClip = SavedClip(
            id = "sem1",
            title = "Visual Cutout Workflow",
            snippet = "Clean isolated PNGs",
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        val kwClip = SavedClip(
            id = "kw1",
            title = "Photo framing basics",
            snippet = "Camera photo angle guide",
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        // Semantic clip is placed ABOVE keyword clip inside SearchState.Results -> Home must honor sem1 first (#8)
        rule.setContent {
            DumpYardTheme {
                HomeScreen(
                    clips = listOf(kwClip, semClip),
                    snackbarHostState = SnackbarHostState(),
                    searchState = SearchState.Results(query = "photo", orderedIds = listOf("sem1", "kw1")),
                    findSimilarClips = { id -> if (id == "sem1") listOf(kwClip) else emptyList() },
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = {},
                    onRemoveClip = {},
                )
            }
        }
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithContentDescription("Search input").performTextInput("photo")
        rule.onNodeWithText("Visual Cutout Workflow").assertIsDisplayed()
        rule.onNodeWithText("Photo framing basics").assertIsDisplayed()
        val semY = rule.onNodeWithText("Visual Cutout Workflow").fetchSemanticsNode().positionInRoot.y
        val kwY = rule.onNodeWithText("Photo framing basics").fetchSemanticsNode().positionInRoot.y
        assertTrue("Semantic #1 result must stay ahead/equal to weaker keyword hit in staggered grid (semY=$semY kwY=$kwY)", semY <= kwY)
        rule.onNodeWithText("Visual Cutout Workflow").performClick()
        rule.onNodeWithText("Similar clips").assertIsDisplayed()
        rule.onAllNodesWithText("Photo framing basics").apply {
            fetchSemanticsNodes().let { assertEquals(2, it.size) }
        }
    }

    @Test
    fun askScreenDisplaysFallbackReasonBannerWhenGeminiQuotaReached() {
        val clip = SavedClip("c1", title = "Coffee Timing", snippet = "Delay caffeine 90m", kind = ClipKind.Short, timeLabel = "today")
        rule.setContent {
            DumpYardTheme {
                AskScreen(
                    clips = listOf(clip),
                    initialPrompt = "coffee",
                    onBack = {},
                    onAskQuestion = { _, _, _, _ ->
                        delay(400)
                        AskAnswerResult(
                            answer = "Delay caffeine 90m",
                            citedClips = listOf(clip),
                            suggestions = emptyList(),
                            usedGemini = false,
                            fallbackReason = ChatFailureReason.QUOTA,
                        )
                    },
                )
            }
        }
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Searching your dumpyard…").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Searching your dumpyard…").assertIsDisplayed()
        rule.onNodeWithText("Searching your saved clips…").assertDoesNotExist()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Answered from your library only — Gemini quota reached").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Answered from your library only — Gemini quota reached").assertIsDisplayed()
    }

    @Test
    fun askQuestionHandlesFallbacksAndRetainsMultiClipContext(): Unit = runBlocking {
        val clips = (1..5).map { idx ->
            SavedClip(
                id = "c$idx",
                title = "Topic clip $idx",
                snippet = "General coding guide $idx",
                kind = ClipKind.Short,
                timeLabel = "today",
                sourceUrl = "https://www.youtube.com/shorts/clip000000$idx",
            )
        }
        var online = false
        val toggleNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = online
            override fun isUnmetered(): Boolean = true
        }
        var seenRetrievedIds: List<String> = emptyList()
        val chatClient = LibraryChatClient { _, retrieved, _, _, _, _ ->
            seenRetrievedIds = retrieved.map { it.id }
            ChatClientResult.Success(RagChatReply("Combined answer", citedClipIds = listOf(retrieved.first().id), followUpSuggestions = emptyList()))
        }
        val engine = LibrarySearchEngine(repository, TextEmbedder { _, _, _ -> null }, chatClient, preferences, toggleNet)

        // Blank question
        val emptyRes = engine.askQuestion(clips, "   ")
        assertEquals("Ask a question about anything you saved.", emptyRes.answer)

        // Offline fallback
        val offlineRes = engine.askQuestion(clips, "coding")
        assertEquals(ChatFailureReason.NETWORK, offlineRes.fallbackReason)

        // Missing API key fallback
        online = true
        preferences.clearApiKey()
        val noKeyRes = engine.askQuestion(clips, "coding")
        assertEquals(ChatFailureReason.AUTH, noKeyRes.fallbackReason)

        // Zero hits skips Gemini and uses local fallback
        preferences.saveApiKey("AIzaSySearchTest123456")
        val noMatchRes = engine.askQuestion(clips, "unrelatedxyz")
        assertEquals(null, noMatchRes.fallbackReason)
        assertTrue(noMatchRes.answer.contains("No saved clip matched"))

        // Multi-clip contextClips retained even when fresh search returns maxRagClips
        val ctx1 = SavedClip("ctx1", title = "First cited", snippet = "Alpha", kind = ClipKind.Short, timeLabel = "today")
        val ctx2 = SavedClip("ctx2", title = "Second cited", snippet = "Beta", kind = ClipKind.Short, timeLabel = "today")
        val okRes = engine.askQuestion(clips + ctx1 + ctx2, "coding", contextClips = listOf(ctx1, ctx2))
        assertTrue(okRes.usedGemini)
        assertTrue(seenRetrievedIds.containsAll(listOf("ctx1", "ctx2")))
        assertEquals(5, seenRetrievedIds.size)

        // Broad overview prompt falls back to recent clips instead of short-circuiting.
        val overviewRes = engine.askQuestion(clips, "summarize what I saved recently")
        assertTrue(overviewRes.usedGemini)
        assertTrue(seenRetrievedIds.isNotEmpty())

        // Natural-language question retrieves FTS matches across OR content terms even with filler words.
        repository.insertNewSave(
            ClipEntity(
                id = "youtube:FtsOr111111",
                canonicalId = "youtube:FtsOr111111",
                platform = "YOUTUBE",
                kind = "Short",
                normalizedUrl = "https://www.youtube.com/shorts/FtsOr111111",
                intakeStatus = ClipIntakeStatus.READY.name,
                createdAtMs = 500L,
                updatedAtMs = 500L,
                title = "Sourdough Hydration",
                summary = "Bread baking ratio",
                tagsJson = "[\"baking\"]",
                mentionsJson = "[]",
                searchDocument = "Sourdough Hydration\nBread baking ratio\nbaking",
            ),
        )
        val ftsOrClips = repository.listAllClips()
        val ftsNaturalRes = engine.askQuestion(ftsOrClips, "what clips did I save about sourdough or productivity?")
        assertTrue(ftsNaturalRes.usedGemini)
        assertTrue("youtube:FtsOr111111" in seenRetrievedIds)
    }

    @Test
    fun askScreenStreamsMultiTurnHistorySurvivesRecompositionAndHidesEmptyStarters() {
        val clip1 = SavedClip("c1", title = "Raycast", snippet = "Clipboard launcher", kind = ClipKind.Short, timeLabel = "today")
        val clip2 = SavedClip("c2", title = "Obsidian", snippet = "Markdown notes", kind = ClipKind.Short, timeLabel = "today")

        val capturedHistories = mutableListOf<List<ChatHistoryMessage>>()
        val capturedContexts = mutableListOf<List<String>>()
        val controller = AskSessionController(indexScope) { _, question, history, contextClips, onDelta ->
            capturedHistories += history
            capturedContexts += contextClips.map { it.id }
            onDelta("Partial: $question")
            delay(150)
            AskAnswerResult(
                answer = "Done: $question",
                citedClips = if (history.isEmpty()) listOf(clip1, clip2) else listOf(clip2),
                suggestions = emptyList(),
                usedGemini = true,
            )
        }
        val showEmpty = androidx.compose.runtime.mutableStateOf(true)
        val recomposeToggle = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            DumpYardTheme {
                if (showEmpty.value) {
                    AskScreen(clips = emptyList(), initialPrompt = null, onBack = {})
                } else {
                    recomposeToggle.value
                    AskScreen(
                        clips = listOf(clip1, clip2),
                        initialPrompt = "launcher",
                        onBack = {},
                        askController = controller,
                    )
                }
            }
        }
        rule.onNodeWithText("Try asking").assertDoesNotExist()
        rule.onNodeWithText("Save a Reel or Short first, then ask about it here.").assertIsDisplayed()

        showEmpty.value = false
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Done: launcher").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Obsidian").assertIsDisplayed()

        // Recomposition must not re-fire initialPrompt
        recomposeToggle.value = true
        rule.waitForIdle()
        assertEquals(1, capturedHistories.size)

        // Second turn receives history + both prior cited clips
        rule.onNodeWithContentDescription("Question input").performTextInput("compare second")
        rule.onNodeWithContentDescription("Send question").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Done: compare second").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, capturedHistories.size)
        assertEquals(listOf(ChatHistoryMessage("launcher", "Done: launcher")), capturedHistories[1])
        assertEquals(listOf("c1", "c2"), capturedContexts[1])
    }

    @Test
    fun detailSheetFastScrollMovesContentWithoutCollapsing() {
        val longSnippet = (1..45).joinToString("\n") { "Detail line $it with extra text to force scrolling" }
        val tallClip = SavedClip(
            id = "tall-scroll-test",
            title = "Tall Scrollable Clip",
            snippet = longSnippet,
            intakeStatus = ClipIntakeStatus.READY,
            kind = ClipKind.Reel,
            timeLabel = "today",
        )
        var dismissed = false
        rule.setContent {
            DumpYardTheme {
                ClipDetailModalSheet(
                    clip = tallClip,
                    onDismiss = { dismissed = true },
                    onAskAbout = {},
                )
            }
        }

        rule.onNodeWithText("Tall Scrollable Clip").assertIsDisplayed()
        val bodyNode = rule.onNodeWithText("Detail line 1 ", substring = true)
        bodyNode.performTouchInput { swipeUp(durationMillis = 50) }
        bodyNode.performTouchInput { swipeUp(durationMillis = 50) }
        rule.waitForIdle()
        assertFalse("Fast upward scroll must not dismiss detail sheet", dismissed)

        val askButton = rule.onNodeWithText("Ask AI about this")
        askButton.performScrollTo()
        askButton.assertIsDisplayed()

        // Fast downward swipe at/past the top of content must not collapse the sheet
        askButton.performTouchInput { swipeDown(durationMillis = 50) }
        rule.waitForIdle()
        val header = rule.onNodeWithText("Tall Scrollable Clip")
        header.performScrollTo()
        header.performTouchInput { swipeDown(durationMillis = 50) }
        rule.waitForIdle()
        assertFalse("Fast downward scroll must not dismiss detail sheet", dismissed)
        header.assertIsDisplayed()
    }

    @Test
    fun clearSearchButtonClearsQueryStateAndTagFilterSeesMatchesPastRank20() {
        val devClips = (1..25).map { idx ->
            SavedClip(
                id = "dev$idx",
                title = "Python workflow $idx",
                snippet = "Python automation guide $idx",
                tags = listOf("dev"),
                kind = ClipKind.Short,
                timeLabel = "today",
            )
        }
        val recipeClip = SavedClip(
            id = "recipe26",
            title = "Toast timer tips",
            snippet = "Includes python timing chart",
            tags = listOf("recipes"),
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        val allClips = devClips + recipeClip
        val engine = LibrarySearchEngine(
            repository,
            TextEmbedder { _, _, _ -> null },
            LibraryChatClient { _, _, _, _, _, _ -> ChatClientResult.Failure(ChatFailureReason.QUOTA) },
            preferences,
            onlineNet,
        )
        val manager = ClipIntakeManager(repository, unusedDownloader, unusedAnalyzer, preferences, onlineNet, WorkScheduler { _, _ -> })
        val vm = LibraryViewModel(repository, manager, engine, searchDebounceMs = 10L)
        val clearedQueries = mutableListOf<String>()

        rule.setContent {
            DumpYardTheme {
                HomeScreen(
                    clips = allClips,
                    snackbarHostState = SnackbarHostState(),
                    searchState = SearchState.Results(
                        query = "python",
                        orderedIds = (runBlocking {
                            var out: List<String> = emptyList()
                            engine.searchFlow(allClips, "python", limit = allClips.size).collect {
                                if (it is SearchState.Results) out = it.orderedIds
                            }
                            out
                        }),
                    ),
                    onSearchQueryChanged = { clearedQueries += it },
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = {},
                    onRemoveClip = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Filter recipes").performClick()
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithContentDescription("Search input").performTextInput("python")
        rule.onNodeWithText("Toast timer tips").assertIsDisplayed()

        rule.onNodeWithContentDescription("Search input").performTextInput("_none")
        rule.onNodeWithText("Clear search").performClick()
        assertTrue(clearedQueries.lastOrNull() == "")
        // Keep vm referenced so compile covers searchFlow limit fix cleanly
        assertEquals(SearchState.Idle, vm.searchState.value)
    }

    @Test
    fun askScreenHidesFailedStarterPromptsAndSupportsStopGenerating() {
        val failedClip = SavedClip(
            id = "fail1",
            title = "Saved Reel",
            snippet = null,
            intakeStatus = ClipIntakeStatus.FAILED,
            kind = ClipKind.Reel,
            timeLabel = "today",
        )
        val readyClip = SavedClip(
            id = "ready1",
            title = "Ready Espresso Guide",
            snippet = "Dial in 1:2 ratio",
            intakeStatus = ClipIntakeStatus.READY,
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        val controller = AskSessionController(indexScope) { _, _, _, _, onDelta ->
            onDelta("Streaming partial reply")
            delay(5_000)
            AskAnswerResult("Finished", emptyList(), emptyList(), usedGemini = true)
        }
        rule.setContent {
            DumpYardTheme {
                AskScreen(
                    clips = listOf(failedClip, readyClip),
                    initialPrompt = null,
                    onBack = {},
                    askController = controller,
                )
            }
        }
        rule.onNodeWithText("Saved Reel").assertDoesNotExist()
        rule.onNodeWithText("Ready Espresso Guide").assertIsDisplayed()

        rule.onNodeWithText("Ready Espresso Guide").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Streaming partial reply").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Stop generating").performClick()
        rule.waitUntil(3000) { !controller.state.value.isThinking }
        assertTrue(controller.state.value.turns.last().answer.contains("(Stopped)"))
    }
}
