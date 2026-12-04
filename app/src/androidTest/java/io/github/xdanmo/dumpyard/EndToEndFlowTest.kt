package io.github.xdanmo.dumpyard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.ai.GeminiKeyTester
import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.ai.TransportResponse
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.data.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import io.github.xdanmo.dumpyard.ui.DEBUG_PREVIEW_CLIPS
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.TempVideoDownload
import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.LibraryViewModel
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.ui.home.HomeScreen
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.settings.KeyVault
import io.github.xdanmo.dumpyard.ui.navigation.DumpYardNavHost
import io.github.xdanmo.dumpyard.ui.settings.SettingsViewModel
import io.github.xdanmo.dumpyard.ui.setup.SetupViewModel
import io.github.xdanmo.dumpyard.ui.theme.DumpYardTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Full end-to-end instrumentation tests covering real AndroidKeyStore encryption,
 * AppPreferences persistence, Setup/Replace key flows, Home filtering/add/remove+undo,
 * Search + Clear + Clip Detail, Ask AI + follow-ups, and Settings validation.
 */
@RunWith(AndroidJUnit4::class)
class EndToEndFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private lateinit var context: Context
    private lateinit var keyVault: KeyVault
    private lateinit var preferences: AppPreferences
    private lateinit var db: DumpYardDatabase

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        keyVault = KeyVault(context)
        preferences = AppPreferences(context, keyVault)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun keyVaultAndPreferencesPersistAndRecoverFromCorruption() {
        assertFalse(preferences.hasKey.value)
        assertNull(preferences.maskedKeyTail.value)
        assertNull(preferences.readKeyForRequest())

        preferences.saveApiKey("  AIzaSyDemoKeyValue9fK2  ")
        assertTrue(preferences.hasKey.value)
        assertEquals("••••••••••••9fK2", preferences.maskedKeyTail.value)
        assertEquals("AIzaSyDemoKeyValue9fK2", preferences.readKeyForRequest())

        // Simulate corrupted ciphertext on disk; readKeyForRequest must resync preferences cleanly.
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("ct", "bm90LXZhbGlkLWNpcGhlcnRleHQ=")
            .commit()
        assertNull(preferences.readKeyForRequest())
        assertFalse(preferences.hasKey.value)
        assertNull(preferences.maskedKeyTail.value)

        // Verify Wi-Fi toggle and model persistence survive re-instantiation
        preferences.setWifiOnlyDownloads(false)
        assertEquals("gemini-3.8-flash", preferences.setModelName("models/gemini-3.8-flash"))
        val reloaded = AppPreferences(context, keyVault)
        assertFalse(reloaded.wifiOnlyDownloads.value)
        assertEquals("gemini-3.8-flash", reloaded.modelName.value)
    }

    @Test
    fun setupRejectsEmptyAndMalformedKeysAndAcceptsVerifiedKey() {
        val mockTester = GeminiKeyTester { _, _, _, key ->
            if (key == "AIzaSyValidE2EKey9fK2") {
                TransportResponse(200, """{"candidates":[]}""")
            } else {
                TransportResponse(401, """{"error":{"message":"Unauthorized key"}}""")
            }
        }
        val setupVm = SetupViewModel(preferences, mockTester)
        var completed = false

        rule.setContent {
            DumpYardTheme {
                io.github.xdanmo.dumpyard.ui.setup.SetupScreen(
                    isReplaceMode = false,
                    onCompleted = { completed = true },
                    viewModel = setupVm,
                )
            }
        }

        // Empty test key validation
        rule.onNodeWithText("Test key").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Paste your Gemini API key first.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Paste your Gemini API key first.").assertIsDisplayed()

        // Invalid whitespace key format
        rule.onNode(hasSetTextAction()).performTextInput("bad key spaces")
        rule.onNodeWithText("Continue").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("API keys cannot contain spaces, line breaks, or special characters.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("API keys cannot contain spaces, line breaks, or special characters.").assertIsDisplayed()

        // Unauthorized remote response (401)
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("wrong-key")
        rule.onNodeWithText("Test key").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Invalid key").fetchSemanticsNodes().isNotEmpty()
        }

        // Verified valid key -> saves encrypted in Keystore -> clears input -> completes callback
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("AIzaSyValidE2EKey9fK2")
        rule.onNodeWithText("Test key").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Verified").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Continue").performScrollTo()
        rule.onNodeWithText("Continue").performClick()
        rule.waitUntil(3000) { completed }
        assertTrue(preferences.hasKey.value)
        assertEquals("••••••••••••9fK2", preferences.maskedKeyTail.value)
        assertTrue(setupVm.uiState.value.keyInput.isEmpty())
    }

    @Test
    fun settingsSavedKeyTestAndStaleBannerClearWorks() {
        preferences.saveApiKey("AIzaSyFirstKey0001")
        val mockTester = GeminiKeyTester { _, _, _, key ->
            if (key == "AIzaSyFirstKey0001") TransportResponse(200, "{}") else TransportResponse(401, "{}")
        }
        val settingsVm = SettingsViewModel(preferences, mockTester)

        rule.setContent {
            DumpYardTheme {
                io.github.xdanmo.dumpyard.ui.settings.SettingsScreen(
                    onBack = {},
                    onReplaceKey = {},
                    viewModel = settingsVm,
                )
            }
        }

        rule.onNodeWithText("API key").performClick()
        rule.onNodeWithText("Test key").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Key verified").fetchSemanticsNodes().isNotEmpty()
        }

        // Replacing stored key must clear stale verification banner automatically
        preferences.saveApiKey("AIzaSyReplaced9999")
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Key verified").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithText("••••9999").assertIsDisplayed()
    }

    @Test
    fun homeAddFilterDetailUndoSearchAskAndSettingsFlowsWorkEndToEnd() {
        val sharedPrefs = GlobalContext.get().get<AppPreferences>()
        sharedPrefs.clearCookies()
        sharedPrefs.setWifiOnlyDownloads(true)
        sharedPrefs.setModelName(AppPreferences.DEFAULT_MODEL)
        sharedPrefs.saveApiKey("AIzaSyEndToEndKey9fK2")
        val repository = ClipRepository(db.clipDao(), TxRunner(db))
        kotlinx.coroutines.runBlocking {
            val base = System.currentTimeMillis() - 10_000_000L
            DEBUG_PREVIEW_CLIPS.forEachIndexed { idx, clip ->
                repository.insertNewSave(
                    clip.toEntity().copy(
                        createdAtMs = base - idx * 60_000L,
                        updatedAtMs = base,
                    ),
                )
            }
        }
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        val fakeDownloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
                TempVideoDownload("", hasAudioTrack = true)
            override fun clearTempCache() {}
        }
        val fakeAnalyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
                VideoAnalysisResult.Success(
                    GeminiVideoAnalysis("YT Title", "Summary", emptyList(), emptyList()),
                )
            override suspend fun analyzeVideoFile(videoFile: java.io.File, apiKey: String, model: String, existingTags: List<String>) =
                VideoAnalysisResult.Success(
                    GeminiVideoAnalysis("IG Title", "Summary", emptyList(), emptyList()),
                )
        }
        val intakeManager = ClipIntakeManager(
            repository = repository,
            downloader = fakeDownloader,
            videoAnalyzer = fakeAnalyzer,
            preferences = sharedPrefs,
            networkStatus = onlineNet,
            workScheduler = WorkScheduler { _, _ -> },
        )
        val libraryVm = LibraryViewModel(repository, intakeManager)

        rule.setContent {
            DumpYardTheme {
                DumpYardNavHost(preferences = sharedPrefs, libraryViewModel = libraryVm)
            }
        }

        // 1. Starts directly on Home when key exists without Recent or Filters clutter
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Free background remover for photos").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Recent (7)").assertDoesNotExist()
        rule.onNodeWithText("Filters").assertDoesNotExist()
        rule.onNodeWithText("Reel · today").assertDoesNotExist()

        // 2. Tag-only filtering & toggle back
        rule.onNodeWithContentDescription("Filter ai-tools").performClick()
        rule.onNodeWithText("Free background remover for photos").assertIsDisplayed()
        rule.onAllNodesWithText("Plan a week of meals in ten minutes").fetchSemanticsNodes().isEmpty().let { assertTrue(it) }

        // 3. Add Reel Modal Sheet: validation + adding resets filter + duplicate link opens existing item
        rule.onNodeWithText("dump").performClick()
        rule.onNodeWithText("Add a Reel or Short").assertIsDisplayed()
        rule.onNodeWithText("Save link").assertIsNotEnabled()

        rule.onNodeWithContentDescription("Clip link input").performTextInput("https://evil.example/?next=instagram.com/reel/abc")
        rule.onNodeWithText("Only public Instagram Reels/posts, YouTube Shorts, or YouTube videos work").assertIsDisplayed()
        rule.onNodeWithText("Save link").assertIsNotEnabled()

        rule.onNodeWithContentDescription("Clear link").performClick()
        rule.onNodeWithContentDescription("Clip link input").performTextInput("https://instagram.com/reel/EndToEnd1")
        rule.onNodeWithText("Instagram Reel · Ready to analyze").assertIsDisplayed()
        rule.onNodeWithText("Save link").assertIsEnabled()
        rule.onNodeWithText("Save link").performClick()

        // Filter auto-cleared so newly queued clip appears
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Saved Reel").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Saved Reel").assertIsDisplayed()

        // Sharing/pasting the same video via mobile URL must NOT duplicate and must open existing item
        rule.onNodeWithText("dump").performClick()
        rule.onNodeWithContentDescription("Clip link input").performTextInput("https://m.instagram.com/reels/EndToEnd1/?igsh=xyz")
        rule.onNodeWithText("Save link").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Already saved — opening existing item").fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithText("Remove").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Retry now").assertIsDisplayed()

        // 4. Detail -> Remove -> Undo restores item
        rule.onNodeWithText("Remove").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Saved Reel").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Saved Reel").fetchSemanticsNodes().isNotEmpty()
        }

        // 5. Real-time Home Search: expands bar with simple "Search" placeholder, pushes Settings & Add out, filters live
        val collapsedSearchWidth = rule.onNodeWithText("Search").fetchSemanticsNode().boundsInRoot.width
        rule.onNodeWithText("Search").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodesWithContentDescription("Ask AI").fetchSemanticsNodes().isEmpty()
        }
        val expandedSearchWidth = rule.onNodeWithContentDescription("Search input").fetchSemanticsNode().boundsInRoot.width
        assertTrue(expandedSearchWidth > collapsedSearchWidth)
        rule.onNodeWithText("Search").assertIsDisplayed()
        rule.onNodeWithContentDescription("Search input").performTextInput("zzz_missing_term")
        rule.onNodeWithText("No exact word match for \"zzz_missing_term\".").assertIsDisplayed()
        rule.onNodeWithContentDescription("Clear search").performClick()
        rule.onNodeWithText("Saved Reel").assertIsDisplayed()

        rule.onNodeWithContentDescription("Search input").performTextInput("background")
        rule.onNodeWithText("Free background remover for photos").assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText("Plan a week of meals in ten minutes").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("Free background remover for photos").performClick()
        rule.onNodeWithText("today").assertIsDisplayed()
        rule.onNodeWithText("Reel · today").assertDoesNotExist()
        rule.onNodeWithText("Mentioned").assertIsDisplayed()
        rule.onNodeWithText("Ask AI about this").performClick()

        // 6. Ask AI: video link follow-up & source card inspection & composer send
        rule.onNodeWithText("Ask AI").assertIsDisplayed()
        rule.onNodeWithText("Show the link").performClick()
        rule.onAllNodesWithText("SampleBgCut1", substring = true)
            .onFirst()
            .assertIsDisplayed()

        rule.onNodeWithContentDescription("Question input").performTextInput("morning habits")
        rule.onNodeWithContentDescription("Send question").performClick()
        rule.onNodeWithText("Five habits for a focused morning").assertIsDisplayed()

        // Tapping cited SourceClipCard opens Clip Detail modal directly from Ask AI
        rule.onNodeWithText("Five habits for a focused morning").performClick()
        rule.onNodeWithText("Mentioned").assertIsDisplayed()
        Espresso.pressBack()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Mentioned").fetchSemanticsNodes().isEmpty()
        }
        // Modal sheet dismissal MUST keep Ask AI open underneath!
        rule.onNodeWithText("Ask AI").assertIsDisplayed()

        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Free background remover for photos").fetchSemanticsNodes().isNotEmpty()
        }

        // Closing inline Home Search restores Settings + Ask AI buttons and full library
        rule.onNodeWithContentDescription("Close search").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithContentDescription("Ask AI").fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithText("Saved Reel").fetchSemanticsNodes().isNotEmpty()
        }

        // Open Settings and verify Local workspace section was removed
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Local workspace").assertDoesNotExist()
        rule.onNodeWithText("Gemini").assertIsDisplayed()
        rule.onNodeWithText("••••9fK2").assertIsDisplayed()

        // Tag inline management works cleanly in Settings
        rule.onNodeWithText("Tags").performScrollTo()
        rule.onNodeWithText("Tags").performClick()
        rule.onNodeWithText("Tags (rename, merge, or remove)").performScrollTo()
        rule.onNodeWithText("Tags (rename, merge, or remove)").assertIsDisplayed()
        rule.onNodeWithText("Tags").performClick()

        // Diagnostics & Backup controls expand cleanly
        rule.onNodeWithText("Export or import library").performScrollTo()
        rule.onNodeWithText("Export or import library").performClick()
        rule.onNodeWithText("Export zip").performScrollTo()
        rule.onNodeWithText("Export zip").assertIsDisplayed()
        rule.onNodeWithText("Export or import library").performClick()

        rule.onNodeWithText("Model").performScrollTo()
        rule.onNodeWithText("Model").performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performScrollTo()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextClearance()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("bad model spaces")
        rule.onNodeWithText("Save").performScrollTo()
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Model name must be a non-empty identifier without spaces.").performScrollTo()
        rule.onNodeWithText("Model name must be a non-empty identifier without spaces.").assertIsDisplayed()

        rule.onNodeWithText("gemini-flash-latest").performScrollTo()
        rule.onNodeWithText("gemini-flash-latest").performClick()
        rule.onNodeWithText("Model updated to gemini-flash-latest.").performScrollTo()
        rule.onNodeWithText("Model updated to gemini-flash-latest.").assertIsDisplayed()

        rule.onNodeWithText("Download on Wi-Fi only").performScrollTo()
        rule.onNodeWithText("Download on Wi-Fi only").performClick()
        rule.onAllNodes(isToggleable()).onFirst().assertIsOff()
        val persistedPrefs = AppPreferences(context, keyVault)
        assertFalse(persistedPrefs.wifiOnlyDownloads.value)
        assertEquals("gemini-flash-latest", persistedPrefs.modelName.value)

        // Downloader update button & Cookies fallback notice are wired in Settings
        rule.onNodeWithText("yt-dlp engine").performScrollTo()
        rule.onNodeWithText("yt-dlp engine").performClick()
        rule.onNodeWithText("Update downloader").performScrollTo()
        rule.onNodeWithText("Update downloader").assertIsDisplayed()

        rule.onNodeWithText("Cookies (advanced fallback)").performScrollTo()
        rule.onNodeWithText("Cookies (advanced fallback)").performClick()
        rule.onNodeWithText("secondary account", substring = true).performScrollTo()
        rule.onNodeWithText("secondary account", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Save cookies").performScrollTo()
        rule.onNodeWithText("Save cookies").assertIsDisplayed()

        rule.onNodeWithText("Auto-update downloader (weekly)").performScrollTo()
        rule.onNodeWithText("Auto-update downloader (weekly)").assertIsDisplayed()
        rule.onNodeWithText("Google Gemini API Terms").performScrollTo()
        rule.onNodeWithText("Google Gemini API Terms").assertIsDisplayed()

        // Open Replace key and back safely
        rule.onNodeWithText("API key").performScrollTo()
        rule.onNodeWithText("API key").performClick()
        rule.onNodeWithText("Test key").assertIsDisplayed()
        rule.onNodeWithText("Replace key").performClick()
        rule.onNodeWithText("Replace Gemini key").assertIsDisplayed()
        Espresso.pressBack()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Settings").assertIsDisplayed()
    }

    @Test
    fun queuedDetailSheetRetryRunsClipImmediately() {
        val sharedPrefs = AppPreferences(context, keyVault).apply {
            saveApiKey("AIzaSyUiRetryQueuedKey99")
            setWifiOnlyDownloads(false)
        }
        val repository = ClipRepository(db.clipDao(), TxRunner(db))
        runBlocking {
            repository.insertNewSave(
                ClipEntity(
                    id = "youtube:QueuedUi111",
                    canonicalId = "youtube:QueuedUi111",
                    platform = "YOUTUBE",
                    kind = "Short",
                    normalizedUrl = "https://www.youtube.com/shorts/QueuedUi111",
                    intakeStatus = ClipIntakeStatus.QUEUED.name,
                    createdAtMs = 1000L,
                    updatedAtMs = 1000L,
                    title = "Pending Queued Short",
                ),
            )
        }
        val immediateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val intakeManager = ClipIntakeManager(
            repository = repository,
            downloader = FakeDownloader(),
            videoAnalyzer = FakeAnalyzer(
                onYouTube = { _, _, _, _ ->
                    VideoAnalysisResult.Success(
                        GeminiVideoAnalysis(
                            title = "Immediate Analyzed Short",
                            summary = "Processed straight from detail sheet Retry now.",
                            mentions = emptyList(),
                            tags = listOf("quick"),
                        ),
                    )
                },
            ),
            preferences = sharedPrefs,
            networkStatus = FakeNetworkStatus(),
            workScheduler = RecordingScheduler(),
            immediateScope = immediateScope,
        )
        val libraryVm = LibraryViewModel(repository, intakeManager)

        try {
            rule.setContent {
                DumpYardTheme {
                    DumpYardNavHost(preferences = sharedPrefs, libraryViewModel = libraryVm)
                }
            }
            rule.waitUntil(3000) {
                rule.onAllNodesWithText("Pending Queued Short").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Pending Queued Short").performClick()
            rule.onNodeWithText("Retry now").assertIsDisplayed()
            rule.onNodeWithText("Retry now").performClick()
            rule.waitUntil(5000) {
                rule.onAllNodesWithText("Immediate Analyzed Short").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onAllNodesWithText("Immediate Analyzed Short").onFirst().assertIsDisplayed()
            assertEquals(
                ClipIntakeStatus.READY,
                runBlocking { repository.findByCanonicalId("youtube:QueuedUi111")?.intakeStatus },
            )
        } finally {
            immediateScope.cancel()
        }
    }

    @Test
    fun longPressDumpReadsClipboardValidatesWrongLinkAndDetailSheetCapsAt75Percent() {
        val longClip = SavedClip(
            id = "instagram:TallDetail1",
            title = "Long Summary Clip",
            snippet = List(12) { "Paragraph ${it + 1} with lots of takeaways and detailed notes for testing sheet height cap." }
                .joinToString("\n\n"),
            mentions = List(12) { "Tool$it (app) — Long description item $it" },
            tags = listOf("tools", "productivity", "design"),
            intakeStatus = ClipIntakeStatus.READY,
            kind = ClipKind.Reel,
            timeLabel = "today",
            sourceUrl = "https://www.instagram.com/reel/TallDetail1/",
        )
        var dumpedUrl: String? = null
        val clips = mutableListOf<SavedClip>()

        rule.setContent {
            DumpYardTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                HomeScreen(
                    clips = clips + longClip,
                    snackbarHostState = snackbarHostState,
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = { dumpedUrl = it },
                    onRemoveClip = {},
                )
            }
        }

        val cm = context.getSystemService(ClipboardManager::class.java)
        rule.runOnUiThread {
            cm.setPrimaryClip(ClipData.newPlainText("bad", "https://example.com/not-a-reel"))
        }
        rule.onNodeWithText("dump").performTouchInput { longClick() }
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Only public Instagram Reels/posts", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(dumpedUrl)

        rule.runOnUiThread {
            cm.setPrimaryClip(ClipData.newPlainText("reel", "Check this out https://www.instagram.com/reel/HoldDump99/"))
        }
        rule.onNodeWithText("dump").performTouchInput { longClick() }
        rule.waitUntil(3000) { dumpedUrl != null }
        assertEquals("https://www.instagram.com/reel/HoldDump99/", dumpedUrl)

        // Open tall clip in detail sheet and verify sheet stays <= 75% of screen height while scrolling reaches bottom CTA.
        rule.onNodeWithText("Long Summary Clip").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithText("Mentioned").fetchSemanticsNodes().isNotEmpty()
        }
        val sheetTop = rule.onNodeWithText("today").fetchSemanticsNode().boundsInWindow.top
        val sheetHeightPx = context.resources.displayMetrics.heightPixels - sheetTop
        assertTrue(
            "Detail sheet height ($sheetHeightPx px) must stay <= 75% of screen height (${context.resources.displayMetrics.heightPixels} px)",
            sheetHeightPx <= context.resources.displayMetrics.heightPixels * 0.75f,
        )
        rule.onNodeWithText("Ask AI about this").performScrollTo().assertIsDisplayed()
    }
}
