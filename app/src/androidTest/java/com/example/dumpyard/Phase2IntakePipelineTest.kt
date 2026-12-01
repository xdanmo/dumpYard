package com.example.dumpyard

import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.dumpyard.data.ClipIntakeStatus
import com.example.dumpyard.data.ClipRepository
import com.example.dumpyard.data.DownloadErrorKind
import com.example.dumpyard.data.DumpYardDatabase
import com.example.dumpyard.downloader.DownloaderUpdateResult
import com.example.dumpyard.downloader.MediaDownloadResult
import com.example.dumpyard.downloader.MediaDownloader
import com.example.dumpyard.downloader.VideoMetadata
import com.example.dumpyard.downloader.YtDlpDownloader
import com.example.dumpyard.queue.ClipIntakeManager
import com.example.dumpyard.queue.IntakeEnqueueResult
import com.example.dumpyard.queue.NetworkStatusProvider
import com.example.dumpyard.queue.WorkScheduler
import com.example.dumpyard.settings.AppPreferences
import com.example.dumpyard.settings.KeyVault
import com.example.dumpyard.share.ShareReceiverActivity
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

@RunWith(AndroidJUnit4::class)
class Phase2IntakePipelineTest {
    private lateinit var context: Context
    private lateinit var db: DumpYardDatabase
    private lateinit var keyVault: KeyVault
    private lateinit var preferences: AppPreferences
    private lateinit var repository: ClipRepository

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase(DumpYardDatabase.DB_NAME)
        db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        keyVault = KeyVault(context)
        preferences = AppPreferences(context, keyVault)
        preferences.setWifiOnlyDownloads(false)
        repository = ClipRepository(db.clipDao(), preferences)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun offlineAirplaneSavePersistsAndRecoversWithMetadataAndDownloadOnRetry() = runBlocking {
        var online = false
        val fakeNetwork = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = online
            override fun isUnmetered(): Boolean = online
        }
        val scheduled = mutableListOf<String>()
        val fakeScheduler = WorkScheduler { clipId, _ -> scheduled += clipId }
        val mediaFile = File(context.cacheDir, "fake_clip.mp4").apply { writeBytes(ByteArray(2048)) }
        val thumbFile = File(context.cacheDir, "fake_thumb.jpg").apply { writeBytes(ByteArray(512)) }
        var seenCookies: String? = null

        preferences.saveCookies("# Netscape HTTP Cookie File\n.instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tabc")
        val fakeDownloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
            override suspend fun fetchMetadata(url: String, cookiesContent: String?): VideoMetadata {
                seenCookies = cookiesContent
                return VideoMetadata(
                    title = "Morning espresso dialing guide",
                    caption = "Grind finer and pre-warm portafilter #espresso #coffee",
                    uploader = "@barista_lab",
                    hashtags = listOf("espresso", "coffee"),
                    durationSec = 42,
                    uploadDate = "Nov 30, 2025",
                    thumbnailUrl = "https://cdn.example/thumb.jpg",
                )
            }

            override suspend fun downloadSmallMp4(url: String, canonicalId: String, cookiesContent: String?): MediaDownloadResult =
                MediaDownloadResult(mediaFile.absolutePath, mediaFile.length())

            override suspend fun saveSmallThumbnail(thumbnailUrl: String?, canonicalId: String): String =
                thumbFile.absolutePath
        }

        val manager = ClipIntakeManager(repository, fakeDownloader, preferences, fakeNetwork, fakeScheduler)

        // 1. Offline airplane intake still saves item in Room with Retry state
        val queued = manager.intakeLink("https://www.youtube.com/shorts/Vid999888?feature=share")
        assertTrue(queued is IntakeEnqueueResult.Queued)
        assertTrue((queued as IntakeEnqueueResult.Queued).offlineSaved)
        val offlineSaved = repository.findByCanonicalId("youtube:Vid999888")!!
        assertEquals(ClipIntakeStatus.FAILED, offlineSaved.intakeStatus)
        assertEquals(DownloadErrorKind.NETWORK, offlineSaved.errorKind)
        assertEquals("Retry now", offlineSaved.retryActionLabel)

        // 2. Duplicate via watch URL and youtu.be must return existing item instead of inserting twice
        val dupWatch = manager.intakeLink("https://www.youtube.com/watch?v=Vid999888")
        assertTrue(dupWatch is IntakeEnqueueResult.Duplicate)
        assertEquals(offlineSaved.id, (dupWatch as IntakeEnqueueResult.Duplicate).existingClip.id)

        val dupShort = manager.intakeLink("https://youtu.be/Vid999888")
        assertTrue(dupShort is IntakeEnqueueResult.Duplicate)

        // 3. Reconnect and retry completes metadata, thumbnail, encrypted cookies pass-through, and MP4
        online = true
        assertTrue(manager.retryClip(offlineSaved.id))
        assertTrue(manager.processClip(offlineSaved.id))

        val completed = repository.findByCanonicalId("youtube:Vid999888")!!
        assertEquals(ClipIntakeStatus.READY, completed.intakeStatus)
        assertEquals("Morning espresso dialing guide", completed.title)
        assertEquals("@barista_lab", completed.uploader)
        assertEquals(listOf("espresso", "coffee"), completed.hashtags)
        assertEquals(42, completed.durationSec)
        assertEquals(thumbFile.absolutePath, completed.thumbnailPath)
        assertEquals(mediaFile.absolutePath, completed.mediaPath)
        assertTrue(seenCookies?.contains("sessionid") == true)
        assertTrue(File(context.cacheDir, "cookies_tmp").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun metadataIsPreservedWhenDownloadFailsAndAutoUpdateRecoversAfterRepeatedFailures() = runBlocking {
        preferences.recordDownloaderStatus("2025.10.01", System.currentTimeMillis())
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        val fakeScheduler = WorkScheduler { _, _ -> }
        val mediaFile = File(context.cacheDir, "fake_recovered.mp4").apply { writeBytes(ByteArray(1024)) }
        var downloadAttempts = 0
        var updatedTriggered = false

        val flakyDownloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = if (updatedTriggered) "2026.02.01" else "2025.10.01"
            override suspend fun updateBinary(): DownloaderUpdateResult {
                updatedTriggered = true
                return DownloaderUpdateResult.Updated("2026.02.01")
            }

            override suspend fun fetchMetadata(url: String, cookiesContent: String?): VideoMetadata =
                VideoMetadata(
                    title = "AI code review tricks",
                    caption = "Caption link saved here #devtools",
                    uploader = "@devtips",
                    hashtags = listOf("devtools"),
                    durationSec = 28,
                    uploadDate = "Dec 1, 2025",
                    thumbnailUrl = null,
                )

            override suspend fun downloadSmallMp4(url: String, canonicalId: String, cookiesContent: String?): MediaDownloadResult {
                downloadAttempts += 1
                if (!updatedTriggered) {
                    throw RuntimeException("HTTP Error 429: Too Many Requests")
                }
                return MediaDownloadResult(mediaFile.absolutePath, mediaFile.length())
            }

            override suspend fun saveSmallThumbnail(thumbnailUrl: String?, canonicalId: String): String? = null
        }

        val manager = ClipIntakeManager(repository, flakyDownloader, preferences, onlineNet, fakeScheduler)
        val first = manager.intakeLink("https://www.instagram.com/reel/MetaKeep1/") as IntakeEnqueueResult.Queued
        assertFalse(manager.processClip(first.clip.id))

        // Metadata MUST survive download failure with METADATA_ONLY state
        val afterFail = repository.findByCanonicalId("instagram:MetaKeep1")!!
        assertEquals(ClipIntakeStatus.METADATA_ONLY, afterFail.intakeStatus)
        assertEquals("AI code review tricks", afterFail.title)
        assertEquals("Caption link saved here #devtools", afterFail.caption)
        assertEquals("@devtips", afterFail.uploader)
        assertEquals(DownloadErrorKind.RATE_LIMITED, afterFail.errorKind)
        assertEquals("Retry later", afterFail.retryActionLabel)

        // Third consecutive failure triggers automatic update + immediate recovery
        preferences.consecutiveDownloadFailures = AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD - 1
        assertTrue(manager.processClip(first.clip.id))
        assertTrue(updatedTriggered)
        assertEquals("2026.02.01", preferences.ytdlpVersion.value)
        assertEquals(ClipIntakeStatus.READY, repository.findByCanonicalId("instagram:MetaKeep1")!!.intakeStatus)
        assertEquals(0, preferences.consecutiveDownloadFailures)
    }

    @Test
    fun bundledYtDlpInitializesAndReportsVersionOnAndroid() = runBlocking {
        val realDownloader = YtDlpDownloader(context)
        val version = realDownloader.currentVersion()
        assertNotNull("youtubedl-android version should initialize cleanly", version)
        assertTrue(version!!.isNotBlank())
    }

    @Test
    fun shareReceiverActivitySavesSharedUrlToDatabase() {
        val shareIntent = Intent(context, ShareReceiverActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Watch this reel: https://www.instagram.com/reel/SharedSheet99/?igsh=test")
        }
        ActivityScenario.launch<ShareReceiverActivity>(shareIntent).use {
            val realDb = DumpYardDatabase.create(context)
            runBlocking {
                var found = realDb.clipDao().findByCanonicalId("instagram:SharedSheet99")
                var attempts = 0
                while (found == null && attempts < 20) {
                    kotlinx.coroutines.delay(100)
                    found = realDb.clipDao().findByCanonicalId("instagram:SharedSheet99")
                    attempts += 1
                }
                assertNotNull("ShareReceiverActivity should persist shared Reel in Room", found)
                assertEquals("https://www.instagram.com/reel/SharedSheet99/", found!!.normalizedUrl)
            }
            realDb.close()
        }
    }

    @Test
    fun clearingCookiesRemovesEncryptedVaultEntry() {
        preferences.saveCookies("session_cookie=abc123")
        assertTrue(preferences.hasCookies.value)
        assertNotNull(preferences.readCookiesForRequest())

        preferences.clearCookies()
        assertFalse(preferences.hasCookies.value)
        assertNull(preferences.readCookiesForRequest())
    }
}
