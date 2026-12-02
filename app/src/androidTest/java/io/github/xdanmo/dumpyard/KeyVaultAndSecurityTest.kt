package io.github.xdanmo.dumpyard

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.TempVideoDownload
import io.github.xdanmo.dumpyard.downloader.YtDlpDownloader
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.settings.KeyVault
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.ProviderException

@RunWith(AndroidJUnit4::class)
class KeyVaultAndSecurityTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        File(context.cacheDir, "cookies_tmp").deleteRecursively()
    }

    @Test
    fun corruptedCiphertextClearsEntryWhileTransientKeystoreErrorPreservesItAndTailNeedsNoCipher() {
        val realVault = KeyVault(context)
        realVault.saveKey("AIzaSyRealKeyTail9988")
        assertTrue(realVault.hasKey())
        assertEquals("••••••••••••9988", realVault.maskedTail())

        // 1. Transient Keystore/Provider error must NOT delete ciphertext
        val transientVault = KeyVault(
            context = context,
            cipherFactory = { throw ProviderException("Temporary Keystore binder blip") },
        )
        assertNull(transientVault.readKeyForRequest())
        assertTrue("Transient failure must keep stored encrypted key", realVault.hasKey())
        assertEquals("AIzaSyRealKeyTail9988", realVault.readKeyForRequest())

        // 2. AppPreferences cold init reads maskedTail without calling Cipher at all
        val noCryptoVault = KeyVault(
            context = context,
            cipherFactory = { error("Cold init / maskedTail must never touch Cipher") },
        )
        val prefs = AppPreferences(context, noCryptoVault)
        assertTrue(prefs.hasKey.value)
        assertEquals("••••••••••••9988", prefs.maskedKeyTail.value)

        // 3. Tampered/corrupted ciphertext causes AEADBadTagException -> permanent clear
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("ct", "AAAA_tampered_ciphertext_AAAA")
            .commit()
        assertNull(realVault.readKeyForRequest())
        assertFalse("Tampered/invalid ciphertext must be cleared cleanly", realVault.hasKey())
    }

    @Test
    fun withCookiesFileAlwaysDeletesTempFileAndAutoUpdateToggleGatesWeeklyCheck(): Unit = runBlocking {
        val downloader = YtDlpDownloader(context)
        var capturedNormalFile: File? = null
        downloader.withCookiesFile(".instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tabc") { file ->
            capturedNormalFile = file
            assertNotNull(file)
            assertTrue(file!!.exists())
        }
        assertFalse("Cookie temp file must be deleted on normal return", capturedNormalFile!!.exists())

        var capturedThrownFile: File? = null
        runCatching {
            downloader.withCookiesFile(".instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tabc") { file ->
                capturedThrownFile = file
                assertTrue(file!!.exists())
                throw IllegalStateException("Simulated download failure")
            }
        }
        assertFalse("Cookie temp file must be deleted when download throws", capturedThrownFile!!.exists())

        // #22: Auto-update toggle off prevents checkWeeklyUpdateIfDue from invoking updateBinary()
        val db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        try {
            val prefs = AppPreferences(context, KeyVault(context))
            var updates = 0
            val spyDownloader = object : MediaDownloader {
                override suspend fun currentVersion(): String = "2026.01.01"
                override suspend fun updateBinary(): DownloaderUpdateResult {
                    updates += 1
                    return DownloaderUpdateResult.Updated("2026.02.01")
                }
                override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
                    TempVideoDownload("", false)
                override fun clearTempCache() {}
            }
            val unusedAnalyzer = object : VideoAnalyzer {
                override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
                    error("Unused")
                override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                    error("Unused")
            }
            val onlineNet = object : NetworkStatusProvider {
                override fun isOnline(): Boolean = true
                override fun isUnmetered(): Boolean = true
            }
            val manager = ClipIntakeManager(
                repository = ClipRepository(db.clipDao(), TxRunner(db)),
                downloader = spyDownloader,
                videoAnalyzer = unusedAnalyzer,
                preferences = prefs,
                networkStatus = onlineNet,
                workScheduler = WorkScheduler { _, _ -> },
            )
            assertTrue(prefs.autoUpdateDownloader.value)
            prefs.setAutoUpdateDownloader(false)
            assertNull(manager.checkWeeklyUpdateIfDue())
            assertEquals(0, updates)

            prefs.setAutoUpdateDownloader(true)
            assertNotNull(manager.checkWeeklyUpdateIfDue())
            assertEquals(1, updates)
        } finally {
            db.close()
        }
    }
}
