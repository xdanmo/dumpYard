package io.github.xdanmo.dumpyard

import android.content.Context
import androidx.room.Room
import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.VideoAnalysisResult
import io.github.xdanmo.dumpyard.ai.VideoAnalyzer
import io.github.xdanmo.dumpyard.data.DumpYardDatabase
import io.github.xdanmo.dumpyard.downloader.DownloaderUpdateResult
import io.github.xdanmo.dumpyard.downloader.MediaDownloader
import io.github.xdanmo.dumpyard.downloader.TempVideoDownload
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import java.io.File

internal object TestDb {
    fun inMemory(context: Context): DumpYardDatabase =
        Room.inMemoryDatabaseBuilder(context, DumpYardDatabase::class.java)
            .allowMainThreadQueries()
            .build()
}

internal class FakeNetworkStatus(
    var online: Boolean = true,
    var unmetered: Boolean = true,
) : NetworkStatusProvider {
    override fun isOnline(): Boolean = online
    override fun isUnmetered(): Boolean = unmetered
}

internal class RecordingScheduler : WorkScheduler {
    val immediate = mutableListOf<String>()
    val delayed = mutableListOf<Pair<String, Long>>()

    override fun enqueueIntake(clipId: String, wifiOnly: Boolean) {
        immediate += clipId
    }

    override fun enqueueDelayedRetry(clipId: String, wifiOnly: Boolean, delayMinutes: Long) {
        delayed += clipId to delayMinutes
    }
}

internal class FakeDownloader(
    var onDownload: suspend (String, String, String?) -> TempVideoDownload = { _, _, _ -> TempVideoDownload("", true) },
    var onUpdate: suspend () -> DownloaderUpdateResult = { DownloaderUpdateResult.AlreadyUpToDate("2026.02.01") },
) : MediaDownloader {
    override suspend fun currentVersion(): String = "2026.02.01"
    override suspend fun updateBinary(): DownloaderUpdateResult = onUpdate()
    override suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?) =
        onDownload(url, canonicalId, cookiesContent)
    override fun clearTempCache() {}
}

internal class FakeAnalyzer(
    var onYouTube: suspend (String, String, String, List<String>) -> VideoAnalysisResult = { _, _, _, _ ->
        VideoAnalysisResult.Success(GeminiVideoAnalysis("YT", "Summary", emptyList(), emptyList()))
    },
    var onFile: suspend (File, String, String, List<String>) -> VideoAnalysisResult = { _, _, _, _ ->
        VideoAnalysisResult.Success(GeminiVideoAnalysis("IG", "Summary", emptyList(), emptyList()))
    },
) : VideoAnalyzer {
    override suspend fun analyzeYouTubeUrl(youtubeUrl: String, apiKey: String, model: String, existingTags: List<String>) =
        onYouTube(youtubeUrl, apiKey, model, existingTags)
    override suspend fun analyzeVideoFile(videoFile: File, apiKey: String, model: String, existingTags: List<String>) =
        onFile(videoFile, apiKey, model, existingTags)
}
