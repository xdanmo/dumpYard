package io.github.xdanmo.dumpyard

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.xdanmo.dumpyard.ai.ChatClientResult
import io.github.xdanmo.dumpyard.ai.ChatFailureReason
import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.ai.LibraryChatClient
import io.github.xdanmo.dumpyard.ai.RagChatReply
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.backup.BackupManager
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.data.toBlob
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.TempVideoDownload
import io.github.xdanmo.dumpyard.downloader.YtDlpDownloader
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.IntakeEnqueueResult
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.ProcessOutcome
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.search.LibrarySearchEngine
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.settings.KeyVault
import io.github.xdanmo.dumpyard.share.ShareReceiverActivity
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
import org.koin.core.context.GlobalContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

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
        db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        keyVault = KeyVault(context)
        preferences = AppPreferences(context, keyVault)
        preferences.saveApiKey("AIzaSyPipeKey1234")
        preferences.setWifiOnlyDownloads(false)
        repository = ClipRepository(db.clipDao(), TxRunner(db))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun youtubeGoesDirectlyToGeminiWithoutDownloadAndDeduplicatesAcrossUrls() = runBlocking {
        var online = false
        val fakeNetwork = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = online
            override fun isUnmetered(): Boolean = online
        }
        var downloadCalls = 0
        val fakeDownloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?): TempVideoDownload {
                downloadCalls += 1
                error("Direct YouTube link must not call downloadTempMp4")
            }

            override fun clearTempCache() {}
        }
        var analyzedUrl: String? = null
        val fakeAnalyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>): VideoAnalysisResult {
                analyzedUrl = youtubeUrl
                return VideoAnalysisResult.Success(
                    GeminiVideoAnalysis(
                        title = "Morning Focus Routine",
                        summary = "Explains delaying coffee and tackling deep work first.",
                        mentions = listOf("Deep Work (book) — Focused work framework"),
                        tags = listOf("focus", "habits"),
                    ),
                )
            }

            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                error("Should analyze YouTube directly")
        }

        val manager = ClipIntakeManager(repository, fakeDownloader, fakeAnalyzer, preferences, fakeNetwork, WorkScheduler { _, _ -> })

        val queued = manager.intakeLink("https://www.youtube.com/shorts/Vid99988811?feature=share") as IntakeEnqueueResult.Queued
        assertTrue(queued.offlineSaved)
        val offlineSaved = repository.findByCanonicalId("youtube:Vid99988811")!!
        assertEquals(ClipIntakeStatus.FAILED, offlineSaved.intakeStatus)
        assertEquals("https://www.youtube.com/shorts/Vid99988811", offlineSaved.sourceUrl)

        val dupWatch = manager.intakeLink("https://www.youtube.com/watch?v=Vid99988811") as IntakeEnqueueResult.Duplicate
        assertEquals(offlineSaved.id, dupWatch.existingClip.id)
        val dupShort = manager.intakeLink("https://youtu.be/Vid99988811") as IntakeEnqueueResult.Duplicate
        assertEquals(offlineSaved.id, dupShort.existingClip.id)

        online = true
        assertTrue(manager.retryClip(offlineSaved.id))
        assertEquals(ProcessOutcome.Done, manager.processClip(offlineSaved.id))

        assertEquals(0, downloadCalls)
        assertEquals("https://www.youtube.com/watch?v=Vid99988811", analyzedUrl)

        val completed = repository.findByCanonicalId("youtube:Vid99988811")!!
        assertEquals(ClipIntakeStatus.READY, completed.intakeStatus)
        assertEquals("Morning Focus Routine", completed.title)
        assertEquals("Explains delaying coffee and tackling deep work first.", completed.snippet)
        assertEquals(listOf("Deep Work (book) — Focused work framework"), completed.mentions)
        assertEquals(listOf("focus", "habits"), completed.tags)
        assertEquals("https://www.youtube.com/shorts/Vid99988811", completed.sourceUrl)
    }

    @Test
    fun instagramTempDownloadsWithAudioSendsToGeminiDeletesTempFileAndAutoUpdatesOnRepeatedFailures() = runBlocking {
        preferences.recordDownloaderStatus("2025.10.01", System.currentTimeMillis())
        preferences.saveCookies("# Netscape\n.instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tabc")
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        val tempMp4 = File(context.cacheDir, "ig_temp_clip.mp4").apply { writeBytes(ByteArray(2048)) }
        var seenCookies: String? = null
        var updatedTriggered = false

        val downloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = if (updatedTriggered) "2026.02.01" else "2025.10.01"
            override suspend fun updateBinary(): DownloaderUpdateResult {
                updatedTriggered = true
                return DownloaderUpdateResult.Updated("2026.02.01")
            }

            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?): TempVideoDownload {
                seenCookies = cookiesContent
                if (!updatedTriggered) {
                    throw RuntimeException("HTTP Error 429: Too Many Requests")
                }
                tempMp4.writeBytes(ByteArray(2048))
                return TempVideoDownload(tempMp4.absolutePath, hasAudioTrack = true)
            }

            override fun clearTempCache() {}
        }
        val analyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
                error("Unused")

            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>): VideoAnalysisResult {
                assertTrue(videoFile.exists())
                return VideoAnalysisResult.Success(
                    GeminiVideoAnalysis(
                        title = "Background Remover App",
                        summary = "Demonstrates removing backgrounds cleanly using PhotoRoom.",
                        mentions = listOf("PhotoRoom (app) — Background remover"),
                        tags = listOf("photo", "ai"),
                    ),
                )
            }
        }

        val manager = ClipIntakeManager(repository, downloader, analyzer, preferences, onlineNet, WorkScheduler { _, _ -> })
        val queued = manager.intakeLink("https://www.instagram.com/reel/TempClean1/") as IntakeEnqueueResult.Queued
        assertTrue(manager.processClip(queued.clip.id) is ProcessOutcome.Permanent)

        val failed = repository.findByCanonicalId("instagram:TempClean1")!!
        assertEquals(ClipIntakeStatus.FAILED, failed.intakeStatus)
        assertEquals(DownloadErrorKind.RATE_LIMITED, failed.errorKind)
        assertEquals(0, preferences.consecutiveDownloadFailures)
        assertEquals("https://www.instagram.com/reel/TempClean1/", failed.sourceUrl)

        preferences.consecutiveDownloadFailures = AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD - 1
        assertEquals(ProcessOutcome.Done, manager.processClip(queued.clip.id))
        assertTrue(updatedTriggered)
        assertTrue(seenCookies?.contains("sessionid") == true)
        assertFalse("Temp video file MUST be deleted immediately after Gemini analysis", tempMp4.exists())

        val ready = repository.findByCanonicalId("instagram:TempClean1")!!
        assertEquals(ClipIntakeStatus.READY, ready.intakeStatus)
        assertEquals("Background Remover App", ready.title)
        assertEquals(listOf("PhotoRoom (app) — Background remover"), ready.mentions)
        assertEquals("https://www.instagram.com/reel/TempClean1/", ready.sourceUrl)
    }

    @Test
    fun tempVideoWithoutAudioTrackIsRejectedAndCleanedUp() = runBlocking {
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        val silentFile = File(context.cacheDir, "silent_only.mp4").apply { writeBytes(ByteArray(1024)) }
        val downloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
                TempVideoDownload(silentFile.absolutePath, hasAudioTrack = false)
            override fun clearTempCache() {}
        }
        val analyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) = error("Unused")
            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                error("Should not upload silent stream without audio track")
        }

        val manager = ClipIntakeManager(repository, downloader, analyzer, preferences, onlineNet, WorkScheduler { _, _ -> })
        val queued = manager.intakeLink("https://www.instagram.com/reel/NoAudio99/") as IntakeEnqueueResult.Queued
        assertTrue(manager.processClip(queued.clip.id) is ProcessOutcome.Permanent)
        assertFalse("Silent temp file must still be deleted in finally", silentFile.exists())
        val saved = repository.findByCanonicalId("instagram:NoAudio99")!!
        assertEquals(DownloadErrorKind.UNSUPPORTED, saved.errorKind)
    }

    @Test
    fun bundledYtDlpInitializesAndReportsVersionOnAndroid() = runBlocking {
        AppDiagnostics.clear()
        val realDownloader = YtDlpDownloader(context)
        val version = realDownloader.currentVersion()
        assertNotNull(
            "youtubedl-android version should initialize cleanly: ${AppDiagnostics.snapshot().takeLast(5)}",
            version,
        )
        assertTrue(version!!.isNotBlank())
    }

    @Test
    fun shareReceiverActivitySavesSharedUrlToDatabase() {
        val realDb = GlobalContext.get().get<DumpYardDatabase>()
        runBlocking {
            realDb.clipDao().deleteById("instagram:SharedSheet99")
            realDb.clipDao().deleteById("youtube:ShareSht991")
        }
        val shareIntent = Intent(context, ShareReceiverActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Watch this reel: https://www.instagram.com/reel/SharedSheet99/?igsh=test")
        }
        ActivityScenario.launch<ShareReceiverActivity>(shareIntent).use {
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
        }

        val ytClipShareIntent = Intent(context, ShareReceiverActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            clipData = ClipData.newPlainText(
                "Short",
                "Watch (https://www.youtube.com/shorts/ShareSht991?si=abc)!",
            )
        }
        ActivityScenario.launch<ShareReceiverActivity>(ytClipShareIntent).use {
            runBlocking {
                var found = realDb.clipDao().findByCanonicalId("youtube:ShareSht991")
                var attempts = 0
                while (found == null && attempts < 20) {
                    kotlinx.coroutines.delay(100)
                    found = realDb.clipDao().findByCanonicalId("youtube:ShareSht991")
                    attempts += 1
                }
                assertNotNull("ShareReceiverActivity should persist ClipData Short in Room", found)
                assertEquals("https://www.youtube.com/shorts/ShareSht991", found!!.normalizedUrl)
            }
        }
    }

    @Test
    fun clearingCookiesRemovesEncryptedVaultEntry() {
        preferences.saveCookies("# Netscape\n.instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tabc123")
        assertTrue(preferences.hasCookies.value)
        assertNotNull(preferences.readCookiesForRequest())

        preferences.clearCookies()
        assertFalse(preferences.hasCookies.value)
        assertNull(preferences.readCookiesForRequest())
    }

    @Test
    fun hybridSearchRagEditingTagMergeAndBackupKeepStrictlyMinimalFields(): Unit = runBlocking {
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        val fakeDownloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
                TempVideoDownload("", true)
            override fun clearTempCache() {}
        }
        val seenExistingTagsCalls = mutableListOf<List<String>>()
        val fakeAnalyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>): VideoAnalysisResult {
                seenExistingTagsCalls += existingTags
                return if (youtubeUrl.contains("Obsidian123")) {
                    VideoAnalysisResult.Success(
                        GeminiVideoAnalysis(
                            title = "Obsidian Markdown Tips",
                            summary = "Organizing local vault notes.",
                            mentions = listOf("Obsidian (app) — Local markdown workspace"),
                            tags = listOf("notes", "ai-tools"),
                        ),
                    )
                } else {
                    VideoAnalysisResult.Success(
                        GeminiVideoAnalysis(
                            title = "Raycast Quick AI",
                            summary = "Fast launcher workflows and clipboard history.",
                            mentions = listOf("Raycast (app) — Programmable app launcher & clipboard manager"),
                            tags = listOf("launcher", "ai-tools"),
                        ),
                    )
                }
            }
            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                error("Unused")
        }
        val embedder = TextEmbedder { text, _, _ ->
            if (text.contains("clipboard", ignoreCase = true) || text.contains("paste manager", ignoreCase = true)) {
                floatArrayOf(1f, 0f, 0f)
            } else {
                floatArrayOf(0f, 1f, 0f)
            }
        }
        val chatClient = LibraryChatClient { _, retrieved, _, _, _, _ ->
            val first = retrieved.firstOrNull()
                ?: return@LibraryChatClient ChatClientResult.Failure(io.github.xdanmo.dumpyard.ai.ChatFailureReason.PARSE)
            ChatClientResult.Success(
                RagChatReply(
                    answer = "Try ${first.title}.",
                    citedClipIds = listOf(first.id),
                    followUpSuggestions = listOf("Show the link"),
                ),
            )
        }

        val manager = ClipIntakeManager(repository, fakeDownloader, fakeAnalyzer, preferences, onlineNet, WorkScheduler { _, _ -> }, embedder)
        val searchEngine = LibrarySearchEngine(repository, embedder, chatClient, preferences, onlineNet)
        val backupManager = BackupManager(repository)

        // First real upload must not receive sample preview tags; second upload must receive real saved tags
        val queued = manager.intakeLink("https://youtu.be/Raycast1234") as IntakeEnqueueResult.Queued
        assertEquals(ProcessOutcome.Done, manager.processClip(queued.clip.id))
        assertEquals(emptyList<String>(), seenExistingTagsCalls.first())

        val queued2 = manager.intakeLink("https://youtu.be/Obsidian123") as IntakeEnqueueResult.Queued
        assertEquals(ProcessOutcome.Done, manager.processClip(queued2.clip.id))
        assertTrue("launcher" in seenExistingTagsCalls.last())
        assertTrue("ai-tools" in seenExistingTagsCalls.last())
        val ftsHits = repository.searchFtsIds("Rayca")
        assertTrue(ftsHits.contains("youtube:Raycast1234"))

        val allClips = repository.listAllClips()
        val semanticHits = searchEngine.hybridSearch(allClips, "paste manager")
        assertTrue(semanticHits.any { it.id == "youtube:Raycast1234" })
        val ragReply = searchEngine.askQuestion(allClips, "what app helps with paste manager?")
        assertTrue(ragReply.usedGemini)
        assertEquals("youtube:Raycast1234", ragReply.citedClips.first().id)

        repository.updateClipDetails(
            "youtube:Raycast1234",
            ClipEditDraft(
                title = "Raycast Pro Workflows",
                summary = "Fast mac launcher",
                mentions = listOf("Raycast (app) — Clipboard history and AI commands"),
                tags = listOf("ai-tools", "workflow"),
            ),
        )
        repository.mergeTagAcrossClips("ai-tools", "productivity")
        val edited = repository.findByCanonicalId("youtube:Raycast1234")!!
        assertEquals("Raycast Pro Workflows", edited.title)
        assertTrue("productivity" in edited.tags)

        preferences.saveApiKey("AIzaSySecretBackupTestKey")
        preferences.saveCookies(".instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tSecretCookieVal")
        val baos = ByteArrayOutputStream()
        val exported = backupManager.exportToZip(baos)
        assertEquals(2, exported.clipCount)
        val zipBytes = baos.toByteArray()
        val dumpedText = ZipInputStream(ByteArrayInputStream(zipBytes)).use { zin ->
            zin.nextEntry
            zin.bufferedReader().readText()
        }
        assertFalse(dumpedText.contains("AIzaSySecretBackupTestKey"))
        assertFalse(dumpedText.contains("SecretCookieVal"))
        assertFalse(dumpedText.contains("websites_json"))
        assertFalse(dumpedText.contains("category_name"))

        val dupImport = backupManager.importFromZip(ByteArrayInputStream(zipBytes))
        assertEquals(0, dupImport.importedCount)
        assertEquals(2, dupImport.skippedCount)
    }

    @Test
    fun migration3To4RebuildsFtsAndStartupRecoversInterruptedAndQuotaJobs(): Unit = runBlocking {
        // Verify SQLite migration v3 -> v4 preserves rows and enables clips_fts search.
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(3) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                "CREATE TABLE `clips` (`id` TEXT NOT NULL, `canonicalId` TEXT NOT NULL, `platform` TEXT NOT NULL, `kind` TEXT NOT NULL, `normalizedUrl` TEXT NOT NULL, `intakeStatus` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL, `title` TEXT NOT NULL, `summary` TEXT, `tagsJson` TEXT NOT NULL, `mentionsJson` TEXT NOT NULL, `errorKind` TEXT, `errorMessage` TEXT, `retryActionLabel` TEXT, `sampleDateLabel` TEXT, `isSample` INTEGER NOT NULL, `embeddingText` TEXT, PRIMARY KEY(`id`))",
                            )
                            db.execSQL("CREATE VIRTUAL TABLE `clips_fts` USING FTS4(`title` TEXT NOT NULL, `summary` TEXT)")
                            db.execSQL(
                                "INSERT INTO `clips` VALUES ('youtube:Mig1','youtube:Mig1','YOUTUBE','Short','https://www.youtube.com/shorts/Mig1','READY',100,100,'Raycast Quick AI','Clipboard workflow','[\"ai\"]','[]',NULL,NULL,NULL,NULL,0,NULL)",
                            )
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    },
                )
                .build(),
        )
        helper.use {
            val sdb = it.writableDatabase
            DumpYardDatabase.MIGRATION_3_4.migrate(sdb)
            sdb.query("SELECT clips.id FROM clips JOIN clips_fts ON clips.rowid = clips_fts.docid WHERE clips_fts MATCH 'Rayca*'").use { cursor ->
                assertTrue("MIGRATION_3_4 should index migrated rows into clips_fts", cursor.moveToFirst())
                assertEquals("youtube:Mig1", cursor.getString(0))
            }
        }

        // Verify resumePendingJobs, 429 delayed quota retry, and AlreadyUpToDate resetting failure counter.
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        var updateCalls = 0
        val downloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.02.01"
            override suspend fun updateBinary(): DownloaderUpdateResult {
                updateCalls += 1
                return DownloaderUpdateResult.AlreadyUpToDate("2026.02.01")
            }
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
                throw RuntimeException("HTTP Error 429: Too Many Requests")
            override fun clearTempCache() {}
        }
        val quotaAnalyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
                VideoAnalysisResult.Failure(DownloadErrorKind.GEMINI_QUOTA, "Quota exhausted", "Retry later")
            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                VideoAnalysisResult.Failure(DownloadErrorKind.GEMINI_QUOTA, "Quota exhausted", "Retry later")
        }
        val scheduledImmediate = mutableListOf<String>()
        var backfillCalls = 0
        val scheduler = object : WorkScheduler {
            override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {
                scheduledImmediate += clipId
            }

            override fun enqueueEmbeddingBackfill() {
                backfillCalls += 1
            }
        }
        var fakeNowMs = System.currentTimeMillis()
        val manager = ClipIntakeManager(
            repository = repository,
            downloader = downloader,
            videoAnalyzer = quotaAnalyzer,
            preferences = preferences,
            networkStatus = onlineNet,
            workScheduler = scheduler,
            clockMs = { fakeNowMs },
        )

        val q = manager.intakeLink("https://youtu.be/QuotaClip11") as IntakeEnqueueResult.Queued
        repository.markStatus(q.clip.id, ClipIntakeStatus.ANALYZING)
        scheduledImmediate.clear()
        assertEquals(1, manager.resumePendingJobs())
        assertEquals(listOf("youtube:QuotaClip11"), scheduledImmediate)
        assertEquals(ClipIntakeStatus.QUEUED, repository.findByCanonicalId("youtube:QuotaClip11")!!.intakeStatus)

        // recoverStuckJobs skips fresh ANALYZING jobs and rescues jobs > 25m old.
        repository.markStatus(q.clip.id, ClipIntakeStatus.ANALYZING)
        scheduledImmediate.clear()
        assertTrue(manager.retryClip(q.clip.id)) // returns true but does NOT re-enqueue active job
        assertEquals(emptyList<String>(), scheduledImmediate)
        assertEquals(0, manager.recoverStuckJobs())
        fakeNowMs += 30L * 60L * 1_000L
        assertEquals(1, manager.recoverStuckJobs())
        assertEquals(listOf("youtube:QuotaClip11"), scheduledImmediate)

        assertEquals(ProcessOutcome.RetryLater(DownloadErrorKind.GEMINI_QUOTA), manager.processClip(q.clip.id))
        assertEquals(ClipIntakeStatus.WAITING_QUOTA, repository.findByCanonicalId("youtube:QuotaClip11")!!.intakeStatus)

        manager.markGaveUp(q.clip.id, DownloadErrorKind.GEMINI_QUOTA)
        val gaveUp = repository.findByCanonicalId("youtube:QuotaClip11")!!
        assertEquals(ClipIntakeStatus.FAILED, gaveUp.intakeStatus)
        assertEquals(DownloadErrorKind.GEMINI_QUOTA, gaveUp.errorKind)

        preferences.consecutiveDownloadFailures = AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD
        assertEquals(DownloaderUpdateResult.AlreadyUpToDate("2026.02.01"), manager.updateDownloader())
        assertEquals(0, preferences.consecutiveDownloadFailures)

        // Imported rows must ignore file's transient intake_status and derive status strictly from summary presence.
        val importedJson = """{"format_version":2,"clips":[{"canonical_id":"youtube:ImportTest1","platform":"YOUTUBE","kind":"Short","normalized_url":"https://www.youtube.com/shorts/ImportTest1","intake_status":"ANALYZING","title":"Imported"}]}"""
        val zos = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zos).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry(BackupManager.ARCHIVE_ENTRY_NAME))
            zip.write(importedJson.toByteArray())
            zip.closeEntry()
        }
        BackupManager(repository).importFromZip(ByteArrayInputStream(zos.toByteArray()))
        val importedClip = repository.findByCanonicalId("youtube:ImportTest1")!!
        assertEquals(ClipIntakeStatus.FAILED, importedClip.intakeStatus)
        assertEquals(BackupManager.MISSING_ANALYSIS_MESSAGE, importedClip.errorMessage)
    }

    @Test
    fun undoDeletePreservesFullEntityAndTagMergeIsTransactional(): Unit = runBlocking {
        val blob = floatArrayOf(1f, 0f, 0f).toBlob()
        val original = io.github.xdanmo.dumpyard.data.ClipEntity(
            id = "youtube:Undo1",
            canonicalId = "youtube:Undo1",
            platform = "YOUTUBE",
            kind = "Short",
            normalizedUrl = "https://www.youtube.com/shorts/Undo1",
            intakeStatus = ClipIntakeStatus.READY.name,
            createdAtMs = 12345L,
            updatedAtMs = 67890L,
            title = "Undo Full Test",
            summary = "Preserves vector & timestamps.",
            tagsJson = "[\"alpha\",\"beta\"]",
            mentionsJson = "[\"Item (app)\"]",
            embedding = blob,
            embeddingDim = 3,
            embeddingModel = "gemini-embedding-001",
            searchDocument = "Undo Full Test\nPreserves vector & timestamps.\nItem (app)\nalpha\nbeta",
        )
        assertTrue(repository.insertNewSave(original))

        val saved = repository.findByCanonicalId("youtube:Undo1")!!
        val deleted = repository.removeClip(saved)
        assertNotNull(deleted)
        assertEquals(original, deleted)
        repository.restoreEntity(deleted!!)
        assertEquals(original, repository.findEntityById("youtube:Undo1"))

        val clip2 = original.copy(
            id = "youtube:Undo2",
            canonicalId = "youtube:Undo2",
            normalizedUrl = "https://www.youtube.com/shorts/Undo2",
        )
        assertTrue(repository.insertNewSave(clip2))
        runCatching {
            repository.transformTagAcrossClips("alpha", "gamma") {
                throw IllegalStateException("abort tx")
            }
        }
        assertTrue(repository.findByCanonicalId("youtube:Undo1")!!.tags.contains("alpha"))
        assertTrue(repository.findByCanonicalId("youtube:Undo2")!!.tags.contains("alpha"))
    }

    @Test
    fun shareLinkResolvesRedirectAndDeduplicatesAgainstDirectReelUrl(): Unit = runBlocking {
        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        val unusedDownloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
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
        val manager = ClipIntakeManager(
            repository = repository,
            downloader = unusedDownloader,
            videoAnalyzer = unusedAnalyzer,
            preferences = preferences,
            networkStatus = onlineNet,
            workScheduler = WorkScheduler { _, _ -> },
            shareRedirectResolver = { shareUrl ->
                if (shareUrl == "https://www.instagram.com/share/TokenResolve1/") {
                    "https://www.instagram.com/reel/ResolvedAbC/?igsh=xyz"
                } else {
                    null
                }
            },
        )

        val first = manager.intakeLink("https://www.instagram.com/share/TokenResolve1/") as IntakeEnqueueResult.Queued
        assertEquals("instagram:ResolvedAbC", first.clip.canonicalId)
        assertEquals("https://www.instagram.com/reel/ResolvedAbC/", first.clip.sourceUrl)

        val second = manager.intakeLink("https://instagram.com/reel/ResolvedAbC/") as IntakeEnqueueResult.Duplicate
        assertEquals(first.clip.id, second.existingClip.id)

        // When redirect returns null (blocked/timeout), fallback keeps instagram:share_<token>.
        val fallback = manager.intakeLink("https://www.instagram.com/share/TokenBlocked2/") as IntakeEnqueueResult.Queued
        assertEquals("instagram:share_TokenBlocked2", fallback.clip.canonicalId)
    }

    @Test
    fun nonDefaultModelFallsBackToDefaultOnQuotaForIntakeAndAskAi(): Unit = runBlocking {
        preferences.saveApiKey("AIzaSyQuotaFallbackKey")
        preferences.setModelName("gemini-3.8-flash")

        val onlineNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = true
            override fun isUnmetered(): Boolean = true
        }
        var downloadCalls = 0
        val tempMp4 = File(context.cacheDir, "ig_quota_fallback.mp4")
        val downloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = "2026.02.01"
            override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.02.01")
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?): TempVideoDownload {
                downloadCalls += 1
                tempMp4.writeBytes(ByteArray(1024))
                return TempVideoDownload(tempMp4.absolutePath, hasAudioTrack = true)
            }
            override fun clearTempCache() {}
        }

        val ytModels = mutableListOf<String>()
        val fileModels = mutableListOf<String>()
        val analyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(
                youtubeUrl: String,
                apiKey: String,
                model: String,
                existingTags: List<String>,
            ): VideoAnalysisResult {
                ytModels += model
                return if (model != AppPreferences.DEFAULT_MODEL) {
                    VideoAnalysisResult.Failure(DownloadErrorKind.GEMINI_QUOTA, "Quota exhausted", "Retry later")
                } else {
                    VideoAnalysisResult.Success(
                        GeminiVideoAnalysis(
                            title = "YouTube Quota Fallback",
                            summary = "Analyzed via fallback flash-lite model.",
                            mentions = listOf("DumpYard (app)"),
                            tags = listOf("tools"),
                        ),
                    )
                }
            }

            override suspend fun analyzeVideoFile(
                videoFile: File,
                apiKey: String,
                model: String,
                existingTags: List<String>,
            ): VideoAnalysisResult {
                assertTrue(videoFile.exists())
                fileModels += model
                return if (model != AppPreferences.DEFAULT_MODEL) {
                    VideoAnalysisResult.Failure(DownloadErrorKind.GEMINI_QUOTA, "Quota exhausted", "Retry later")
                } else {
                    VideoAnalysisResult.Success(
                        GeminiVideoAnalysis(
                            title = "Reel Quota Fallback",
                            summary = "Reused downloaded file on fallback model.",
                            mentions = listOf("ReelApp (app)"),
                            tags = listOf("design"),
                        ),
                    )
                }
            }
        }

        val manager = ClipIntakeManager(repository, downloader, analyzer, preferences, onlineNet, WorkScheduler { _, _ -> })
        val ytQueued = manager.intakeLink("https://youtu.be/QuotaFall11") as IntakeEnqueueResult.Queued
        assertEquals(ProcessOutcome.Done, manager.processClip(ytQueued.clip.id))
        assertEquals(listOf("gemini-3.8-flash", AppPreferences.DEFAULT_MODEL), ytModels)
        assertEquals(ClipIntakeStatus.READY, repository.findByCanonicalId("youtube:QuotaFall11")!!.intakeStatus)

        val igQueued = manager.intakeLink("https://www.instagram.com/reel/QuotaReel1/") as IntakeEnqueueResult.Queued
        assertEquals(ProcessOutcome.Done, manager.processClip(igQueued.clip.id))
        assertEquals(1, downloadCalls)
        assertEquals(listOf("gemini-3.8-flash", AppPreferences.DEFAULT_MODEL), fileModels)
        assertEquals(ClipIntakeStatus.READY, repository.findByCanonicalId("instagram:QuotaReel1")!!.intakeStatus)
        assertFalse(tempMp4.exists())

        val chatModels = mutableListOf<String>()
        val searchEngine = LibrarySearchEngine(
            repository = repository,
            embedder = TextEmbedder { _, _, _ -> null },
            chatClient = LibraryChatClient { _, retrieved, _, _, model, _ ->
                chatModels += model
                if (model != AppPreferences.DEFAULT_MODEL) {
                    ChatClientResult.Failure(ChatFailureReason.QUOTA)
                } else {
                    ChatClientResult.Success(
                        RagChatReply(
                            answer = "Grounded via fallback: ${retrieved.first().title}",
                            citedClipIds = listOf(retrieved.first().id),
                            followUpSuggestions = emptyList(),
                        ),
                    )
                }
            },
            preferences = preferences,
            networkStatus = onlineNet,
        )
        val answer = searchEngine.askQuestion(repository.listAllClips(), "Quota Fallback")
        assertTrue(answer.usedGemini)
        assertNull(answer.fallbackReason)
        assertEquals(listOf("gemini-3.8-flash", AppPreferences.DEFAULT_MODEL), chatModels)
    }

    @Test
    fun retryClipRespectsWifiOnlyOnMeteredNetworkAndFtsHandlesUppercaseOperators(): Unit = runBlocking {
        preferences.setWifiOnlyDownloads(true)
        var online = true
        var unmetered = false
        val meteredNet = object : NetworkStatusProvider {
            override fun isOnline(): Boolean = online
            override fun isUnmetered(): Boolean = unmetered
        }
        val wifiScheduled = mutableListOf<Pair<String, Boolean>>()
        val trackingScheduler = object : WorkScheduler {
            override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {
                wifiScheduled += clipId to wifiOnly
            }
            override fun replaceIntake(clipId: String, wifiOnly: Boolean) {
                wifiScheduled += clipId to wifiOnly
            }
        }
        val manager = ClipIntakeManager(
            repository = repository,
            downloader = object : MediaDownloader {
                override suspend fun currentVersion(): String? = null
                override suspend fun updateBinary() = DownloaderUpdateResult.AlreadyUpToDate(null)
                override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
                    error("Must not download on metered network when wifiOnly is on")
                override fun clearTempCache() {}
            },
            videoAnalyzer = object : VideoAnalyzer {
                override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
                    error("Unused")
                override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                    error("Unused")
            },
            preferences = preferences,
            networkStatus = meteredNet,
            workScheduler = trackingScheduler,
        )

        val ig = manager.intakeLink("https://www.instagram.com/reel/Metered1/") as IntakeEnqueueResult.Queued
        assertTrue(ig.waitingWifi)
        assertEquals(false, manager.retryClip(ig.clip.id))
        assertEquals(0, manager.retryAllFailed())
        assertTrue(wifiScheduled.all { it.second })

        // Even if Wi-Fi is connected right now, retryClip/retryAllFailed must preserve wifiOnly=true in WorkManager.
        unmetered = true
        wifiScheduled.clear()
        assertTrue(manager.retryClip(ig.clip.id))
        assertEquals(1, manager.retryAllFailed())
        assertEquals(listOf("instagram:Metered1" to true, "instagram:Metered1" to true), wifiScheduled)

        // No-op tag rename ("ai" -> "#AI") must not wipe embeddings or rewrite clips.
        assertTrue(
            repository.insertNewSave(
                io.github.xdanmo.dumpyard.data.ClipEntity(
                    id = "youtube:TagNoop1111",
                    canonicalId = "youtube:TagNoop1111",
                    platform = "YOUTUBE",
                    kind = "Short",
                    normalizedUrl = "https://www.youtube.com/shorts/TagNoop1111",
                    intakeStatus = ClipIntakeStatus.READY.name,
                    createdAtMs = 1L,
                    updatedAtMs = 1L,
                    title = "No-op Tag",
                    summary = "Body",
                    tagsJson = "[\"ai\"]",
                    mentionsJson = "[]",
                    embedding = floatArrayOf(1f, 0f).toBlob(),
                    embeddingDim = 2,
                    embeddingModel = "gemini-embedding-001",
                ),
            ),
        )
        assertEquals(0, repository.mergeTagAcrossClips("ai", "#AI"))
        assertNotNull(repository.findEntityById("youtube:TagNoop1111")!!.embedding)

        // FTS4 must not fail on uppercase boolean keywords AND/OR/NOT/NEAR
        assertTrue(
            repository.insertNewSave(
                io.github.xdanmo.dumpyard.data.ClipEntity(
                    id = "youtube:FtsKeyword1",
                    canonicalId = "youtube:FtsKeyword1",
                    platform = "YOUTUBE",
                    kind = "Short",
                    normalizedUrl = "https://www.youtube.com/shorts/FtsKeyword1",
                    intakeStatus = ClipIntakeStatus.READY.name,
                    createdAtMs = 1L,
                    updatedAtMs = 1L,
                    title = "React or Vue comparison",
                    summary = "Why not to use both",
                    tagsJson = "[]",
                    mentionsJson = "[]",
                ),
            ),
        )
        assertTrue(repository.searchFtsIds("React OR Vue").contains("youtube:FtsKeyword1"))
        assertTrue(repository.searchFtsIds("Why NOT").contains("youtube:FtsKeyword1"))
    }
}
