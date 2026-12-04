package io.github.xdanmo.dumpyard.downloader

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDL.UpdateChannel
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

interface MediaDownloader {
    suspend fun currentVersion(): String?
    suspend fun updateBinary(): DownloaderUpdateResult
    suspend fun downloadTempMp4(url: String, canonicalId: String, cookiesContent: String?): TempVideoDownload
    fun clearTempCache()
}

/** Downloads temporary compact MP4s (audio required, height-capped) with single-step yt-dlp + FFmpeg merge. */
class YtDlpDownloader(
    private val context: Context,
) : MediaDownloader {
    private val initMutex = Mutex()

    @Volatile
    private var initialized = false

    private suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(context.applicationContext)
                FFmpeg.getInstance().init(context.applicationContext)
                initialized = true
            }
        }
    }

    private fun readInstalledVersion(): String? =
        YoutubeDL.getInstance().version(context.applicationContext)
            ?: YoutubeDL.getInstance().versionName(context.applicationContext)
            ?: YoutubeDL.getInstance()
                .execute(YoutubeDLRequest(emptyList()).addOption("--version"))
                .out
                .trim()
                .takeIf { it.isNotEmpty() }

    override suspend fun currentVersion(): String? = runCatchingCancellable {
        ensureInitialized()
        withContext(Dispatchers.IO) { readInstalledVersion() }
    }.onFailure { AppDiagnostics.logError("Downloader", it) }.getOrNull()

    override suspend fun updateBinary(): DownloaderUpdateResult = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            ensureInitialized()
            val status = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, UpdateChannel._STABLE)
            val ver = readInstalledVersion()
            when (status) {
                UpdateStatus.DONE -> DownloaderUpdateResult.Updated(ver)
                UpdateStatus.ALREADY_UP_TO_DATE, null -> DownloaderUpdateResult.AlreadyUpToDate(ver)
            }
        }.getOrElse { err ->
            AppDiagnostics.logError("DownloaderUpdate", err)
            DownloaderUpdateResult.Failed(
                err.message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(120)
                    ?: "Could not update downloader. Check internet and retry.",
            )
        }
    }

    override suspend fun downloadTempMp4(
        url: String,
        canonicalId: String,
        cookiesContent: String?,
    ): TempVideoDownload = withContext(Dispatchers.IO) {
        ensureInitialized()
        val tempDir = File(context.cacheDir, TMP_MEDIA_DIR).apply { mkdirs() }
        val safeName = safeFileStem(canonicalId)
        deleteStemFiles(tempDir, safeName)

        // Sort by compact resolution (res:480 matches smallest edge on portrait Reels) and prefer muxed audio+video without throwing on codec-less single files.
        val targetTemplate = File(tempDir, "$safeName.%(ext)s").absolutePath
        var keepFile: File? = null
        try {
            val response = withCookiesFile(cookiesContent) { cookieFile ->
                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--no-write-info-json")
                    addOption("--socket-timeout", "25")
                    addOption("--retries", "2")
                    addOption("--max-filesize", MAX_FILESIZE)
                    // Optional `<=?` passes when Instagram omits duration metadata while still enforcing <= 15m when present.
                    addOption("--match-filter", "duration <=? $MAX_DURATION_SEC")
                    addOption("-S", "res:480,ext:mp4:m4a")
                    addOption("-f", "bv*+ba[ext=m4a]/bv*+ba/b[acodec!=none]/b")
                    addOption("--merge-output-format", "mp4")
                    addOption("-o", targetTemplate)
                    cookieFile?.let { addOption("--cookies", it.absolutePath) }
                }
                YoutubeDL.getInstance().execute(request, safeName)
            }
            val downloaded = tempDir.listFiles { f -> f.isFile && f.name.startsWith("$safeName.") && f.length() > 0L }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException(
                    listOf(response.err, response.out)
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                        .trim()
                        .ifEmpty { "Download completed without producing a video file." },
                )
            keepFile = downloaded
            TempVideoDownload(filePath = downloaded.absolutePath, hasAudioTrack = hasAudioTrack(downloaded))
        } finally {
            if (keepFile == null) {
                deleteStemFiles(tempDir, safeName)
            }
        }
    }

    override fun clearTempCache() {
        File(context.cacheDir, TMP_MEDIA_DIR).deleteRecursively()
        File(context.cacheDir, "cookies_tmp").deleteRecursively()
    }

    private fun hasAudioTrack(file: File): Boolean = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).any { idx ->
                extractor.getTrackFormat(idx)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/", ignoreCase = true) == true
            }
        } finally {
            extractor.release()
        }
    }.getOrDefault(true)

    internal suspend inline fun <T> withCookiesFile(cookiesContent: String?, crossinline block: suspend (File?) -> T): T {
        val clean = cookiesContent?.trim()?.takeIf { it.isNotEmpty() } ?: return block(null)
        val tempDir = File(context.cacheDir, "cookies_tmp").apply { mkdirs() }
        val tempFile = File.createTempFile("ck_", ".txt", tempDir).apply {
            setReadable(false, false)
            setReadable(true, true)
            setWritable(false, false)
            setWritable(true, true)
            writeText(clean + "\n")
        }
        return try {
            block(tempFile)
        } finally {
            withContext(NonCancellable) {
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun deleteStemFiles(dir: File, safeName: String) {
        dir.listFiles { f -> f.name.startsWith("$safeName.") }?.forEach { it.delete() }
    }

    private fun safeFileStem(canonicalId: String): String =
        canonicalId.replace(Regex("""[^A-Za-z0-9_-]"""), "_").take(80)

    companion object {
        const val TMP_MEDIA_DIR = "tmp_media"
        const val MAX_DURATION_SEC = 900
        const val MAX_FILESIZE = "150M"
    }
}
