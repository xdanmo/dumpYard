package com.example.dumpyard.downloader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDL.UpdateChannel
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

interface MediaDownloader {
    suspend fun currentVersion(): String?
    suspend fun updateBinary(): DownloaderUpdateResult
    suspend fun fetchMetadata(url: String, cookiesContent: String?): VideoMetadata
    suspend fun downloadSmallMp4(url: String, canonicalId: String, cookiesContent: String?): MediaDownloadResult
    suspend fun saveSmallThumbnail(thumbnailUrl: String?, canonicalId: String): String?
}

/** wraps `youtubedl-android` (`yt-dlp` + `ffmpeg`) for metadata, capped MP4 downloads, thumbnails, and self-updates. */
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

    override suspend fun currentVersion(): String? = runCatching {
        ensureInitialized()
        withContext(Dispatchers.IO) {
            YoutubeDL.getInstance().version(context.applicationContext)
                ?: YoutubeDL.getInstance().versionName(context.applicationContext)
        }
    }.getOrNull()

    override suspend fun updateBinary(): DownloaderUpdateResult = withContext(Dispatchers.IO) {
        runCatching {
            ensureInitialized()
            val status = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, UpdateChannel._STABLE)
            val ver = YoutubeDL.getInstance().version(context.applicationContext)
                ?: YoutubeDL.getInstance().versionName(context.applicationContext)
            when (status) {
                UpdateStatus.DONE -> DownloaderUpdateResult.Updated(ver)
                UpdateStatus.ALREADY_UP_TO_DATE, null -> DownloaderUpdateResult.AlreadyUpToDate(ver)
            }
        }.getOrElse { err ->
            DownloaderUpdateResult.Failed(
                err.message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(120)
                    ?: "Could not update downloader. Check internet and retry.",
            )
        }
    }

    override suspend fun fetchMetadata(url: String, cookiesContent: String?): VideoMetadata =
        withContext(Dispatchers.IO) {
            ensureInitialized()
            withCookiesFile(cookiesContent) { cookieFile ->
                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("--socket-timeout", "20")
                    addOption("--retries", "2")
                    cookieFile?.let { addOption("--cookies", it.absolutePath) }
                }
                val info = YoutubeDL.getInstance().getInfo(request)
                val caption = info.description?.trim()?.takeIf { it.isNotEmpty() }
                VideoMetadata(
                    title = info.title?.trim()?.takeIf { it.isNotEmpty() }
                        ?: info.fulltitle?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "Saved clip",
                    caption = caption,
                    uploader = info.uploader?.trim()?.takeIf { it.isNotEmpty() }
                        ?: info.uploaderId?.trim()?.takeIf { it.isNotEmpty() },
                    hashtags = extractHashtags(caption, info.tags),
                    durationSec = info.duration.takeIf { it > 0 },
                    uploadDate = formatUploadDate(info.uploadDate),
                    thumbnailUrl = info.thumbnail?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) },
                )
            }
        }

    override suspend fun downloadSmallMp4(
        url: String,
        canonicalId: String,
        cookiesContent: String?,
    ): MediaDownloadResult = withContext(Dispatchers.IO) {
        ensureInitialized()
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val safeName = safeFileStem(canonicalId)
        mediaDir.listFiles { f -> f.name.startsWith("$safeName.") }?.forEach { it.delete() }
        val targetTemplate = File(mediaDir, "$safeName.%(ext)s").absolutePath

        withCookiesFile(cookiesContent) { cookieFile ->
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--socket-timeout", "25")
                addOption("--retries", "2")
                addOption(
                    "-f",
                    "bv*[height<=480][ext=mp4]+ba[ext=m4a]/b[height<=480][ext=mp4]/bv*[height<=720][ext=mp4]+ba/b[ext=mp4]/b",
                )
                addOption("--merge-output-format", "mp4")
                addOption("-o", targetTemplate)
                cookieFile?.let { addOption("--cookies", it.absolutePath) }
            }
            YoutubeDL.getInstance().execute(request, safeName)
        }

        val downloaded = mediaDir.listFiles { f -> f.isFile && f.name.startsWith("$safeName.") && f.length() > 0L }
            ?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("Download completed without producing a video file.")
        MediaDownloadResult(filePath = downloaded.absolutePath, byteCount = downloaded.length())
    }

    override suspend fun saveSmallThumbnail(thumbnailUrl: String?, canonicalId: String): String? =
        withContext(Dispatchers.IO) {
            val cleanUrl = thumbnailUrl?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return@withContext null
            runCatching {
                val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val bytes = try {
                    if (conn.responseCode !in 200..299) return@runCatching null
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
                if (bytes.isEmpty()) return@runCatching null

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                val sampleSize = if (maxSide > MAX_THUMB_PX) (maxSide / MAX_THUMB_PX).coerceAtLeast(1) else 1

                val decoded = BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sampleSize },
                ) ?: return@runCatching null

                val scaled = scaleDownIfNeeded(decoded, MAX_THUMB_PX)
                val thumbDir = File(context.filesDir, "thumbnails").apply { mkdirs() }
                val outFile = File(thumbDir, "${safeFileStem(canonicalId)}.jpg")
                FileOutputStream(outFile).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                }
                if (scaled !== decoded) scaled.recycle()
                decoded.recycle()
                outFile.absolutePath.takeIf { outFile.length() > 0L }
            }.getOrNull()
        }

    private inline fun <T> withCookiesFile(cookiesContent: String?, block: (File?) -> T): T {
        val clean = cookiesContent?.trim()?.takeIf { it.isNotEmpty() }
            ?: return block(null)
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
            tempFile.delete()
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDim || largest <= 0) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun safeFileStem(canonicalId: String): String =
        canonicalId.replace(Regex("""[^A-Za-z0-9_-]"""), "_").take(80)

    companion object {
        private const val MAX_THUMB_PX = 480
    }
}
