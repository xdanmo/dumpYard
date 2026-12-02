package io.github.xdanmo.dumpyard

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.ai.ChatClientResult
import io.github.xdanmo.dumpyard.ai.ChatFailureReason
import io.github.xdanmo.dumpyard.ai.LibraryChatClient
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
            rule.onAllNodesWithText("Answered from your library only — Gemini quota reached").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Answered from your library only — Gemini quota reached").assertIsDisplayed()
    }
}
