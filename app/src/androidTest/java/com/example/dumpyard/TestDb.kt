package com.example.dumpyard

import android.content.Context
import androidx.room.Room
import com.example.dumpyard.ai.GeminiVideoAnalysis
import com.example.dumpyard.ai.TextEmbedder
import com.example.dumpyard.ai.VideoAnalysisResult
import com.example.dumpyard.ai.VideoAnalyzer
import com.example.dumpyard.data.DumpYardDatabase
import com.example.dumpyard.downloader.DownloaderUpdateResult
import com.example.dumpyard.downloader.MediaDownloader
import com.example.dumpyard.downloader.TempVideoDownload
import com.example.dumpyard.queue.NetworkStatusProvider
import com.example.dumpyard.queue.WorkScheduler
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
