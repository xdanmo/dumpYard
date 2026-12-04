package io.github.xdanmo.dumpyard

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.ui.DEBUG_PREVIEW_CLIPS
import io.github.xdanmo.dumpyard.ui.ask.AskScreen
import io.github.xdanmo.dumpyard.ui.home.HomeScreen
import io.github.xdanmo.dumpyard.ui.settings.SettingsScreen
import io.github.xdanmo.dumpyard.ui.setup.SetupScreen
import io.github.xdanmo.dumpyard.ui.theme.DumpYardTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies every redesigned UI screen and modal state and saves full-device emulator screenshots. */
@RunWith(AndroidJUnit4::class)
class ScreenRenderVerificationTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun saveScreen(name: String) {
        rule.waitForIdle()
        Thread.sleep(250)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val resolver = rule.activity.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$name.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/dumpyard_shots")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    @Test
    fun renderSetup() {
        rule.setContent {
            DumpYardTheme {
                SetupScreen(
                    isReplaceMode = false,
                    onCompleted = {},
                )
            }
        }
        rule.onNodeWithText("Connect your Gemini key").assertExists()
        rule.onNodeWithText("Paste").assertExists()
        rule.onNodeWithText("Test key").assertExists()
        saveScreen("00_setup")
    }

    @Test
    fun renderHomeDetailAndAddSheet() {
        val clips = mutableStateListOf<SavedClip>().apply { addAll(DEBUG_PREVIEW_CLIPS) }
        rule.setContent {
            DumpYardTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                HomeScreen(
                    clips = clips,
                    snackbarHostState = snackbarHostState,
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = {},
                    onRemoveClip = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Settings").assertExists()
        rule.onNodeWithText("Search").assertExists()
        rule.onNodeWithContentDescription("Ask AI").assertExists()
        rule.onNodeWithText("dump").assertExists()
        rule.onNodeWithText("Free background remover for photos").assertExists()
        saveScreen("01_home_feed")

        // Open Clip Detail modal sheet
        rule.onNodeWithText("Free background remover for photos").performClick()
        rule.onNodeWithText("Mentioned").assertExists()
        rule.onNodeWithText("Ask AI about this").assertExists()
        saveScreen("06_clip_detail")

        // Dismiss detail sheet via Remove or Back? Let's verify Add sheet in separate content setup cleanly.
    }

    @Test
    fun renderAddReelModalSheet() {
        val clips = mutableStateListOf<SavedClip>().apply { addAll(DEBUG_PREVIEW_CLIPS) }
        rule.setContent {
            DumpYardTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                HomeScreen(
                    clips = clips,
                    snackbarHostState = snackbarHostState,
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = {},
                    onRemoveClip = {},
                )
            }
        }
        rule.onNodeWithText("dump").performClick()
        rule.onNodeWithText("Add a Reel or Short").assertExists()
        rule.onNodeWithContentDescription("Clip link input").performTextInput("instagram.com/reel/Cx2k9")
        rule.onNodeWithText("Instagram Reel · Ready to analyze").assertExists()
        saveScreen("04_add_reel")
    }

    @Test
    fun renderSearchActive() {
        val clips = mutableStateListOf<SavedClip>().apply { addAll(DEBUG_PREVIEW_CLIPS) }
        rule.setContent {
            DumpYardTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                HomeScreen(
                    clips = clips,
                    snackbarHostState = snackbarHostState,
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = {},
                    onRemoveClip = {},
                )
            }
        }
        rule.onNodeWithText("Search").performClick()
        rule.waitUntil(3000) {
            rule.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodesWithContentDescription("Ask AI").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithContentDescription("Search input").performTextInput("background remo")
        rule.onNodeWithText("Free background remover for photos").assertExists()
        rule.onNodeWithText("Plan a week of meals in ten minutes").assertDoesNotExist()
        rule.onNodeWithContentDescription("Close search").assertExists()
        saveScreen("02_search_active")
    }

    @Test
    fun renderAskAi() {
        rule.setContent {
            DumpYardTheme {
                AskScreen(
                    clips = DEBUG_PREVIEW_CLIPS,
                    initialPrompt = null,
                    onBack = {},
                )
            }
        }
        rule.onNodeWithText("Describe any reel, tool, or takeaway").assertExists()
        rule.onNodeWithText("Free background remover for photos").performClick()
        rule.onNodeWithText("Removes a photo background in one click, with web tools for batch product edits.").assertExists()
        rule.onNodeWithText("Show the link").assertExists()
        saveScreen("03_ask_ai")
    }

    @Test
    fun renderProfileAndSettings() {
        rule.setContent {
            DumpYardTheme {
                SettingsScreen(
                    onBack = {},
                    onReplaceKey = {},
                )
            }
        }
        rule.onNodeWithText("Settings").assertExists()
        rule.onNodeWithText("Local workspace").assertDoesNotExist()
        rule.onNodeWithText("Gemini").assertExists()
        rule.onNodeWithText("Download on Wi-Fi only").assertExists()
        rule.onNodeWithText("5").performScrollTo()
        val supportBounds = rule.onNodeWithText("Top matching clips included per question (5)")
            .fetchSemanticsNode()
            .boundsInRoot
        val chipBounds = rule.onNodeWithText("5").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected chip ($chipBounds) below text ($supportBounds)",
            chipBounds.top >= supportBounds.bottom - 1f,
        )
        saveScreen("05_profile_settings")
    }

    @Test
    fun renderEmptyHome() {
        rule.setContent {
            DumpYardTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                HomeScreen(
                    clips = emptyList(),
                    snackbarHostState = snackbarHostState,
                    onOpenSettings = {},
                    onOpenAsk = {},
                    onAddClipLink = {},
                    onRemoveClip = {},
                )
            }
        }
        rule.onNodeWithText("Your dumpYard is empty.").assertExists()
        rule.onNodeWithText("dump").assertExists()
        rule.onNodeWithText("Add link").assertDoesNotExist()
    }
}
