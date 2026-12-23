package io.github.xdanmo.dumpyard

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import io.github.xdanmo.dumpyard.ai.EmbedBackfillResult
import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.data.TxRunner
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.TempVideoDownload
import io.github.xdanmo.dumpyard.queue.AndroidNetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.ClipIntakeWorker
import io.github.xdanmo.dumpyard.queue.EmbeddingBackfillWorker
import io.github.xdanmo.dumpyard.queue.IntakeEnqueueResult
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkManagerScheduler
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.settings.KeyVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class QueueAndWorkerTest {
    private lateinit var context: Context
    private lateinit var db: DumpYardDatabase
    private lateinit var repository: ClipRepository
    private lateinit var preferences: AppPreferences

    private val onlineNetwork = object : NetworkStatusProvider {
        override fun isOnline(): Boolean = true
        override fun isUnmetered(): Boolean = true
    }

    private val noopDownloader = object : MediaDownloader {
        override suspend fun currentVersion(): String = "2026.01.01"
        override suspend fun updateBinary(): DownloaderUpdateResult = DownloaderUpdateResult.AlreadyUpToDate("2026.01.01")
        override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
            TempVideoDownload("", hasAudioTrack = true)
        override fun clearTempCache() {}
    }

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences(KeyVault.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java).build()
        val keyVault = KeyVault(context)
        preferences = AppPreferences(context, keyVault).apply {
            saveApiKey("AIzaSyQueueWorker1234")
            setWifiOnlyDownloads(false)
        }
        repository = ClipRepository(db.clipDao(), TxRunner(db))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun executeClipWorkCoversSuccessRetryMaxAttemptsCancelAndCrash(): Unit = runBlocking {
        var mode = "quota"
        val analyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(
                youtubeUrl: String,
                apiKey: String,
                model: String,
                existingTags: List<String>,
            ): VideoAnalysisResult = when (mode) {
                "quota" -> VideoAnalysisResult.Failure(DownloadErrorKind.GEMINI_QUOTA, "Quota exhausted", "Retry later")
                "cancel" -> {
                    repository.markStatus("youtube:WorkClip111", ClipIntakeStatus.ANALYZING)
                    throw CancellationException("Worker cancelled")
                }
                "boom" -> throw IllegalStateException("Crash AIzaSyQueueWorker1234")
                else -> VideoAnalysisResult.Success(
                    GeminiVideoAnalysis("Worker Clip", "Done.", emptyList(), listOf("work")),
                )
            }

            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                error("Unused")
        }
        val manager = ClipIntakeManager(repository, noopDownloader, analyzer, preferences, onlineNetwork, WorkScheduler { _, _ -> })
        val queued = manager.intakeLink("https://youtu.be/WorkClip111") as IntakeEnqueueResult.Queued
        val clipId = queued.clip.id

        var completeNotifications = 0
        var attentionNotifications = 0

        // 1. Quota failure before MAX_ATTEMPTS -> Result.retry()
        val retryRes = ClipIntakeWorker.executeClipWork(
            clipId = clipId,
            runAttemptCount = 1,
            intakeManager = manager,
            onUpdateStage = {},
            onNotifyComplete = { completeNotifications += 1 },
            onNotifyAttention = { attentionNotifications += 1 },
        )
        assertEquals(ListenableWorker.Result.retry(), retryRes)

        // 2. Quota failure at MAX_ATTEMPTS -> markGaveUp + Result.success()
        val gaveUpRes = ClipIntakeWorker.executeClipWork(
            clipId = clipId,
            runAttemptCount = ClipIntakeWorker.MAX_ATTEMPTS,
            intakeManager = manager,
            onUpdateStage = {},
            onNotifyComplete = { completeNotifications += 1 },
            onNotifyAttention = { attentionNotifications += 1 },
        )
        assertEquals(ListenableWorker.Result.success(), gaveUpRes)
        assertEquals(ClipIntakeStatus.FAILED, repository.findByCanonicalId("youtube:WorkClip111")!!.intakeStatus)
        assertTrue(attentionNotifications >= 1)

        // 3. CancellationException resets ANALYZING -> QUEUED and rethrows
        mode = "cancel"
        var cancelledCaught = false
        try {
            ClipIntakeWorker.executeClipWork(
                clipId = clipId,
                runAttemptCount = 0,
                intakeManager = manager,
                onUpdateStage = {},
                onNotifyComplete = {},
                onNotifyAttention = {},
            )
        } catch (_: CancellationException) {
            cancelledCaught = true
        }
        assertTrue(cancelledCaught)
        assertEquals(ClipIntakeStatus.QUEUED, repository.findByCanonicalId("youtube:WorkClip111")!!.intakeStatus)

        // 4. Unexpected throwable marks FAILED with scrubbed message
        mode = "boom"
        val failedRes = ClipIntakeWorker.executeClipWork(
            clipId = clipId,
            runAttemptCount = 0,
            intakeManager = manager,
            onUpdateStage = {},
            onNotifyComplete = {},
            onNotifyAttention = {},
        )
        assertEquals(ListenableWorker.Result.success(), failedRes)
        val afterCrash = repository.findByCanonicalId("youtube:WorkClip111")!!
        assertEquals(ClipIntakeStatus.FAILED, afterCrash.intakeStatus)
        assertTrue(afterCrash.errorMessage?.contains("AIzaSyQueueWorker1234") == false)

        // 5. Success completes and fires completion callback when queue empty
        mode = "ok"
        val doneRes = ClipIntakeWorker.executeClipWork(
            clipId = clipId,
            runAttemptCount = 0,
            intakeManager = manager,
            onUpdateStage = {},
            onNotifyComplete = { completeNotifications += 1 },
            onNotifyAttention = {},
        )
        assertEquals(ListenableWorker.Result.success(), doneRes)
        assertEquals(1, completeNotifications)
    }

    @Test
    fun embeddingBackfillWorkerBatchesStopsOn429AndStopsCleanlyOnAuthError(): Unit = runBlocking {
        listOf("youtube:Bf1", "youtube:Bf2").forEachIndexed { idx, id ->
            repository.insertNewSave(
                ClipEntity(
                    id = id,
                    canonicalId = id,
                    platform = "YOUTUBE",
                    kind = "Short",
                    normalizedUrl = "https://www.youtube.com/shorts/Bf${idx + 1}",
                    intakeStatus = ClipIntakeStatus.READY.name,
                    createdAtMs = 100L + idx,
                    updatedAtMs = 100L + idx,
                    title = "Backfill Clip ${idx + 1}",
                    summary = "Body ${idx + 1}",
                    tagsJson = "[\"tag\"]",
                    mentionsJson = "[]",
                    searchDocument = "Backfill Clip ${idx + 1}\nBody ${idx + 1}",
                ),
            )
        }

        var hit = 0
        val retryAfterFirstEmbedder = object : TextEmbedder {
            override suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray? = null
            override suspend fun embedForBackfill(text: String, apiKey: String): EmbedBackfillResult {
                hit += 1
                return if (hit == 1) EmbedBackfillResult.Ok(FloatArray(768) { 0.1f }) else EmbedBackfillResult.QuotaOrRateLimited
            }
        }
        val firstRun = EmbeddingBackfillWorker.runBackfillPass(
            repository = repository,
            preferences = preferences,
            networkStatus = onlineNetwork,
            embedder = retryAfterFirstEmbedder,
            pauseMs = 0L,
        )
        assertEquals(ListenableWorker.Result.retry(), firstRun)
        assertNotNull(repository.findEntityById("youtube:Bf1")!!.embedding)
        assertNull(repository.findEntityById("youtube:Bf2")!!.embedding)

        val authFailEmbedder = object : TextEmbedder {
            override suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray? = null
            override suspend fun embedForBackfill(text: String, apiKey: String): EmbedBackfillResult = EmbedBackfillResult.AuthError
        }
        val secondRun = EmbeddingBackfillWorker.runBackfillPass(
            repository = repository,
            preferences = preferences,
            networkStatus = onlineNetwork,
            embedder = authFailEmbedder,
            pauseMs = 0L,
        )
        assertEquals(ListenableWorker.Result.success(), secondRun)
        assertNull(repository.findEntityById("youtube:Bf2")!!.embedding)

        val okEmbedder = object : TextEmbedder {
            override suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray? = null
            override suspend fun embedForBackfill(text: String, apiKey: String): EmbedBackfillResult =
                EmbedBackfillResult.Ok(FloatArray(768) { 0.2f })
        }
        val thirdRun = EmbeddingBackfillWorker.runBackfillPass(
            repository = repository,
            preferences = preferences,
            networkStatus = onlineNetwork,
            embedder = okEmbedder,
            pauseMs = 0L,
        )
        assertEquals(ListenableWorker.Result.success(), thirdRun)
        assertNotNull(repository.findEntityById("youtube:Bf2")!!.embedding)
    }

    @Test
    fun extractorOutdatedCountsTowardsAutoUpdateWhileRateLimitDoesNot(): Unit = runBlocking {
        var failMessage = "HTTP Error 429: Too Many Requests"
        var updates = 0
        val dummyMp4 = File(context.cacheDir, "ext_recovered.mp4").apply { writeBytes(ByteArray(512)) }
        val downloader = object : MediaDownloader {
            override suspend fun currentVersion(): String = if (updates > 0) "2026.02.01" else "2026.01.01"
            override suspend fun updateBinary(): DownloaderUpdateResult {
                updates += 1
                return DownloaderUpdateResult.Updated("2026.02.01")
            }
            override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?): TempVideoDownload {
                if (updates > 0) {
                    dummyMp4.writeBytes(ByteArray(512))
                    return TempVideoDownload(dummyMp4.absolutePath, hasAudioTrack = true)
                }
                throw RuntimeException(failMessage)
            }
            override fun clearTempCache() {}
        }
        val analyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
                error("Unused")
            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                VideoAnalysisResult.Success(GeminiVideoAnalysis("Recovered", "Fixed after extractor update.", emptyList(), listOf("fix")))
        }
        val manager = ClipIntakeManager(repository, downloader, analyzer, preferences, onlineNetwork, WorkScheduler { _, _ -> })
        val q = manager.intakeLink("https://www.instagram.com/reel/ExtFail1/") as IntakeEnqueueResult.Queued

        // 429 never increments extractor failure count.
        manager.processClip(q.clip.id)
        assertEquals(0, preferences.consecutiveDownloadFailures)

        // EXTRACTOR_OUTDATED increments consecutiveDownloadFailures and auto-updates + recovers at threshold.
        failMessage = "ERROR: Unable to extract video data; please report this issue"
        repeat(AppPreferences.AUTO_UPDATE_FAILURE_THRESHOLD) {
            manager.processClip(q.clip.id)
        }
        assertEquals(1, updates)
        assertEquals(0, preferences.consecutiveDownloadFailures)
        assertEquals(ClipIntakeStatus.READY, repository.findByCanonicalId("instagram:ExtFail1")!!.intakeStatus)
    }

    @Test
    fun workManagerSchedulerUsesKeepPolicyAndNetworkProviderChecksValidatedState() {
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        val wm = WorkManager.getInstance(context)
        val scheduler = WorkManagerScheduler(context, preferences)

        scheduler.enqueueIntake("youtube:UniqueKeep1", wifiOnly = false)
        val firstInfos = wm.getWorkInfosForUniqueWork(WorkManagerScheduler.uniqueWorkName("youtube:UniqueKeep1")).get()
        assertEquals(1, firstInfos.size)
        val firstId = firstInfos.first().id

        scheduler.enqueueIntake("youtube:UniqueKeep1", wifiOnly = false)
        val secondInfos = wm.getWorkInfosForUniqueWork(WorkManagerScheduler.uniqueWorkName("youtube:UniqueKeep1")).get()
        assertEquals(1, secondInfos.size)
        assertEquals(firstId, secondInfos.first().id)

        scheduler.replaceIntake("youtube:UniqueKeep1", wifiOnly = false)
        val replacedInfos = wm.getWorkInfosForUniqueWork(WorkManagerScheduler.uniqueWorkName("youtube:UniqueKeep1")).get()
        assertEquals(1, replacedInfos.size)
        assertNotEquals(firstId, replacedInfos.first().id)

        scheduler.cancelIntake("youtube:UniqueKeep1")
        val cancelledInfos = wm.getWorkInfosForUniqueWork(WorkManagerScheduler.uniqueWorkName("youtube:UniqueKeep1")).get()
        assertEquals(WorkInfo.State.CANCELLED, cancelledInfos.first().state)

        // Ensure validated internet helper runs without crashing on Android framework network handles.
        val provider = AndroidNetworkStatusProvider(context)
        provider.isOnline()
        provider.isUnmetered()
    }

    @Test
    fun immediateScopeProcessesIntakeKickAndQueuedRetryImmediately(): Unit = runBlocking {
        val immediateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val replaced = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val trackingScheduler = object : WorkScheduler {
            override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {}
            override fun replaceIntake(clipId: String, wifiOnly: Boolean) {
                replaced += clipId
            }
            override fun cancelIntake(clipId: String) {
                cancelled += clipId
            }
        }
        val analyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(
                youtubeUrl: String,
                apiKey: String,
                model: String,
                existingTags: List<String>,
            ): VideoAnalysisResult = VideoAnalysisResult.Success(
                GeminiVideoAnalysis("Immediate Clip", "Processed without waiting.", emptyList(), listOf("fast")),
            )

            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                error("Unused")
        }
        var completeCount = 0
        val manager = ClipIntakeManager(
            repository = repository,
            downloader = noopDownloader,
            videoAnalyzer = analyzer,
            preferences = preferences,
            networkStatus = onlineNetwork,
            workScheduler = trackingScheduler,
            immediateScope = immediateScope,
            onNotifyBatchComplete = { completeCount += 1 },
        )
        suspend fun awaitReady(id: String) {
            repeat(80) {
                if (repository.findByCanonicalId(id)?.intakeStatus == ClipIntakeStatus.READY) return
                delay(25)
            }
            assertEquals(ClipIntakeStatus.READY, repository.findByCanonicalId(id)?.intakeStatus)
        }

        try {
            val queued = manager.intakeLink("https://youtu.be/ImmNow11111") as IntakeEnqueueResult.Queued
            awaitReady(queued.clip.id)
            assertTrue("youtube:ImmNow11111" in cancelled)
            assertTrue(completeCount >= 1)

            val stalled = ClipEntity(
                id = "youtube:StalledQ111",
                canonicalId = "youtube:StalledQ111",
                platform = "YOUTUBE",
                kind = "Short",
                normalizedUrl = "https://www.youtube.com/shorts/StalledQ111",
                intakeStatus = ClipIntakeStatus.QUEUED.name,
                createdAtMs = 1L,
                updatedAtMs = 1L,
                title = "Saved Short",
            )
            assertTrue(repository.insertNewSave(stalled))
            assertEquals(1, manager.kickQueuedJobs())
            awaitReady("youtube:StalledQ111")
            assertTrue("youtube:StalledQ111" in replaced)

            val manualQueued = stalled.copy(
                id = "youtube:ManualQ1111",
                canonicalId = "youtube:ManualQ1111",
                normalizedUrl = "https://www.youtube.com/shorts/ManualQ1111",
            )
            assertTrue(repository.insertNewSave(manualQueued))
            assertTrue(manager.retryClip("youtube:ManualQ1111"))
            awaitReady("youtube:ManualQ1111")
            assertTrue("youtube:ManualQ1111" in replaced)
        } finally {
            immediateScope.cancel()
        }
    }

    @Test
    fun immediateRunnerAndWorkerDoNotDoubleExecuteOnQuota(): Unit = runBlocking {
        val immediateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var calls = 0
        val quotaAnalyzer = object : VideoAnalyzer {
            override suspend fun analyzeYouTubeUrl(
                youtubeUrl: String,
                apiKey: String,
                model: String,
                existingTags: List<String>,
            ): VideoAnalysisResult {
                calls += 1
                return VideoAnalysisResult.Failure(DownloadErrorKind.GEMINI_QUOTA, "Quota exhausted", "Retry later")
            }

            override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
                error("Unused")
        }
        val manager = ClipIntakeManager(
            repository = repository,
            downloader = noopDownloader,
            videoAnalyzer = quotaAnalyzer,
            preferences = preferences,
            networkStatus = onlineNetwork,
            workScheduler = WorkScheduler { _, _ -> },
            immediateScope = immediateScope,
        )
        try {
            val queued = manager.intakeLink("https://youtu.be/NoDupQuota1") as IntakeEnqueueResult.Queued
            repeat(80) {
                if (repository.findByCanonicalId(queued.clip.id)?.intakeStatus == ClipIntakeStatus.WAITING_QUOTA) return@repeat
                delay(25)
            }
            assertEquals(1, calls)

            // Worker attempt 0 reuses immediate outcome without re-calling Gemini; attempt 1 actually retries.
            val attempt0 = ClipIntakeWorker.executeClipWork(queued.clip.id, 0, manager, {}, {}, {})
            assertEquals(ListenableWorker.Result.retry(), attempt0)
            assertEquals(1, calls)

            val attempt1 = ClipIntakeWorker.executeClipWork(queued.clip.id, 1, manager, {}, {}, {})
            assertEquals(ListenableWorker.Result.retry(), attempt1)
            assertEquals(2, calls)
        } finally {
            immediateScope.cancel()
        }
    }
}
