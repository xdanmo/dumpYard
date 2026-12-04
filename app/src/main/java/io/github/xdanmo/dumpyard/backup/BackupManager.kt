package io.github.xdanmo.dumpyard.backup

import android.content.ContentResolver
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import io.github.xdanmo.dumpyard.BuildConfig
import io.github.xdanmo.dumpyard.ai.GeminiEmbedder
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.data.decodeStringList
import io.github.xdanmo.dumpyard.data.encodeStringList
import io.github.xdanmo.dumpyard.data.toFloatArray
import io.github.xdanmo.dumpyard.intake.classifyClipLink
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupExportResult(
    val clipCount: Int,
)

data class BackupImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val invalidSkippedCount: Int = 0,
    val snapshotPath: String? = null,
)

/**
 * Exports and imports portable clip archives (v3, plus v2 compatibility) on Dispatchers.IO.
 * API keys and session cookies are never included.
 */
class BackupManager(
    private val repository: ClipRepository,
    private val workScheduler: WorkScheduler? = null,
    private val contentResolver: ContentResolver? = null,
    private val snapshotDir: File? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun exportToUri(uri: Uri): BackupExportResult = withContext(ioDispatcher) {
        val resolver = requireNotNull(contentResolver) { "ContentResolver is required to export by Uri." }
        val stream = resolver.openOutputStream(uri) ?: error("Could not open backup destination.")
        stream.use { exportToZipInternal(it) }
    }

    suspend fun importFromUri(uri: Uri): BackupImportResult = withContext(ioDispatcher) {
        val resolver = requireNotNull(contentResolver) { "ContentResolver is required to import by Uri." }
        val hasExactEntry = resolver.openInputStream(uri)?.use { probe ->
            ZipInputStream(BufferedInputStream(probe)).use(::containsExactArchiveEntry)
        } ?: error("Could not open selected backup file.")
        val stream = resolver.openInputStream(uri) ?: error("Could not open selected backup file.")
        stream.use {
            importFromZipInternal(
                input = it,
                createSnapshot = true,
                replaceExisting = false,
                preferExactName = hasExactEntry,
            )
        }
    }

    suspend fun restoreSnapshot(snapshotPath: String): BackupImportResult = withContext(ioDispatcher) {
        val file = File(snapshotPath)
        if (!file.exists()) error("Saved pre-import snapshot is no longer available.")
        FileInputStream(file).use {
            importFromZipInternal(
                input = it,
                createSnapshot = false,
                replaceExisting = true,
                preferExactName = true,
            )
        }
    }

    suspend fun exportToZip(output: OutputStream): BackupExportResult = withContext(ioDispatcher) {
        exportToZipInternal(output)
    }

    suspend fun importFromZip(input: InputStream): BackupImportResult = withContext(ioDispatcher) {
        importFromZipInternal(
            input = input,
            createSnapshot = true,
            replaceExisting = false,
            preferExactName = false,
        )
    }

    private suspend fun exportToZipInternal(output: OutputStream): BackupExportResult {
        val encoder = Base64.getEncoder()
        var exportedCount = 0
        repository.withTransaction {
            ZipOutputStream(BufferedOutputStream(output)).use { zip ->
                zip.putNextEntry(ZipEntry(ARCHIVE_ENTRY_NAME))
                val writer = BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8))
                writer.write("{\n")
                writer.write("  \"format_version\": $FORMAT_VERSION,\n")
                writer.write("  \"app_version\": ${JSONObject.quote(BuildConfig.VERSION_NAME)},\n")
                writer.write("  \"exported_at_ms\": ${clockMs()},\n")
                writer.write("  \"embedding_model\": ${JSONObject.quote(GeminiEmbedder.EMBEDDING_MODEL)},\n")
                writer.write("  \"embedding_dim\": ${GeminiEmbedder.EMBEDDING_DIM},\n")
                writer.write("  \"clips\": [\n")
                var offset = 0
                var firstWritten = false
                while (true) {
                    val batch = repository.listExportableBatch(IMPORT_BATCH_SIZE, offset)
                    if (batch.isEmpty()) break
                    for (entity in batch) {
                        if (firstWritten) writer.write(",\n")
                        writer.write("    ")
                        writer.write(entityToJson(entity, encoder).toString())
                        firstWritten = true
                        exportedCount += 1
                    }
                    offset += batch.size
                }
                if (firstWritten) writer.write("\n")
                writer.write("  ]\n")
                writer.write("}\n")
                writer.flush()
                zip.closeEntry()
            }
        }
        AppDiagnostics.log("Backup", "Exported $exportedCount clips (v$FORMAT_VERSION, no keys/cookies)")
        return BackupExportResult(clipCount = exportedCount)
    }

    private suspend fun createPreImportSnapshotIfNeeded(): String? {
        val dir = snapshotDir ?: return null
        if (repository.countClips() <= 0) return null
        return runCatchingCancellable {
            dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(clockMs()))
            var target = File(dir, "$SNAPSHOT_PREFIX$stamp.zip")
            var suffix = 1
            while (target.exists()) {
                target = File(dir, "${SNAPSHOT_PREFIX}${stamp}_$suffix.zip")
                suffix += 1
            }
            FileOutputStream(target).use { out -> exportToZipInternal(out) }
            pruneOldSnapshots(dir)
            target.absolutePath
        }.onFailure { AppDiagnostics.logError("BackupSnapshot", it) }.getOrNull()
    }

    private fun pruneOldSnapshots(dir: File) {
        val snapshots = dir.listFiles { file ->
            file.isFile && file.name.startsWith(SNAPSHOT_PREFIX) && file.name.endsWith(".zip")
        }?.sortedByDescending { it.lastModified() } ?: return
        snapshots.drop(MAX_SNAPSHOTS).forEach { old -> runCatching { old.delete() } }
    }

    private suspend fun importFromZipInternal(
        input: InputStream,
        createSnapshot: Boolean,
        replaceExisting: Boolean,
        preferExactName: Boolean,
    ): BackupImportResult {
        var totalImported = 0
        var totalSkipped = 0
        var totalInvalid = 0
        var snapshotPath: String? = null

        ZipInputStream(BufferedInputStream(input)).use { zip ->
            val targetEntry = seekBackupJsonEntry(zip, preferExactName)
                ?: error("Backup zip did not contain $ARCHIVE_ENTRY_NAME")
            if (createSnapshot) {
                snapshotPath = createPreImportSnapshotIfNeeded()
            }
            val isExactEntryName = targetEntry.name == ARCHIVE_ENTRY_NAME
            val decoder = Base64.getDecoder()

            repository.withTransaction {
                if (replaceExisting) {
                    repository.clearAllClips()
                }
                val limitedStream = CountingLimitInputStream(zip, MAX_UNCOMPRESSED_BYTES)
                val reader = JsonReader(InputStreamReader(limitedStream, Charsets.UTF_8))

                var formatVersion: Int? = null
                var fileEmbeddingModel: String? = null
                var fileEmbeddingDim: Int? = null

                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "format_version" -> {
                            formatVersion = reader.nextInt()
                            if (formatVersion!! > FORMAT_VERSION) {
                                error(NEWER_VERSION_ERROR)
                            }
                        }
                        "embedding_model" -> fileEmbeddingModel = reader.nextStringOrNull()
                        "embedding_dim" -> fileEmbeddingDim = reader.nextIntOrNull()
                        "clips" -> {
                            val counts = readClipsArrayStreaming(reader, decoder)
                            totalImported += counts.imported
                            totalSkipped += counts.skipped
                            totalInvalid += counts.invalid
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()

                val version = formatVersion ?: error("Backup file is missing format_version.")
                if (version > FORMAT_VERSION) error(NEWER_VERSION_ERROR)
                if (!isExactEntryName && version != 2) {
                    error("Backup zip did not contain $ARCHIVE_ENTRY_NAME")
                }
                val embeddingsCompatible = version >= 3 &&
                    fileEmbeddingModel == GeminiEmbedder.EMBEDDING_MODEL &&
                    fileEmbeddingDim == GeminiEmbedder.EMBEDDING_DIM
                repository.finalizeBackupEmbeddings(
                    pendingSentinel = PENDING_EMBED_MODEL,
                    compatible = embeddingsCompatible,
                    model = GeminiEmbedder.EMBEDDING_MODEL,
                )
            }
        }

        runCatchingCancellable {
            workScheduler?.enqueueEmbeddingBackfill()
        }.onFailure { AppDiagnostics.logError("BackupPostImport", it) }
        AppDiagnostics.log(
            "Backup",
            "Imported $totalImported clips ($totalSkipped duplicates, $totalInvalid invalid links skipped)",
        )
        return BackupImportResult(
            importedCount = totalImported,
            skippedCount = totalSkipped,
            invalidSkippedCount = totalInvalid,
            snapshotPath = snapshotPath,
        )
    }

    private fun containsExactArchiveEntry(zip: ZipInputStream): Boolean {
        var entry = zip.nextEntry
        while (entry != null) {
            if (!entry.isDirectory && entry.name == ARCHIVE_ENTRY_NAME) return true
            entry = zip.nextEntry
        }
        return false
    }

    private fun seekBackupJsonEntry(zip: ZipInputStream, preferExactName: Boolean = false): ZipEntry? {
        var entry = zip.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                val name = entry.name
                if (name == ARCHIVE_ENTRY_NAME) return entry
                if (!preferExactName) {
                    val isRootJson = '/' !in name && '\\' !in name && !name.contains("..") &&
                        name.endsWith(".json", ignoreCase = true)
                    if (isRootJson) return entry
                }
            }
            entry = zip.nextEntry
        }
        return null
    }

    private data class BatchCounts(val imported: Int, val skipped: Int, val invalid: Int)

    private suspend fun readClipsArrayStreaming(
        reader: JsonReader,
        decoder: Base64.Decoder,
    ): BatchCounts {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return BatchCounts(0, 0, 0)
        }
        var totalCount = 0
        var imported = 0
        var skipped = 0
        var invalid = 0
        val batch = ArrayList<ClipEntity>(IMPORT_BATCH_SIZE)

        reader.beginArray()
        while (reader.hasNext()) {
            totalCount += 1
            if (totalCount > MAX_CLIPS) {
                error("Backup exceeds the $MAX_CLIPS-clip import limit.")
            }
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                invalid += 1
                continue
            }
            val entity = readSingleClipEntity(reader, decoder)
            if (entity == null) {
                invalid += 1
            } else {
                batch += entity
                if (batch.size >= IMPORT_BATCH_SIZE) {
                    val (ins, dup) = repository.importEntities(batch)
                    imported += ins
                    skipped += dup
                    batch.clear()
                }
            }
        }
        reader.endArray()
        if (batch.isNotEmpty()) {
            val (ins, dup) = repository.importEntities(batch)
            imported += ins
            skipped += dup
        }
        return BatchCounts(imported, skipped, invalid)
    }

    private fun readSingleClipEntity(
        reader: JsonReader,
        decoder: Base64.Decoder,
    ): ClipEntity? {
        val now = clockMs()
        var rawUrl = ""
        var createdAtMs = now
        var updatedAtMs = now
        var title = ""
        var summary: String? = null
        val tags = mutableListOf<String>()
        val mentions = mutableListOf<String>()
        var embeddingBytes: ByteArray? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "normalized_url" -> rawUrl = reader.nextStringOrNull().orEmpty().trim()
                "created_at_ms" -> createdAtMs = reader.nextLongOrNull() ?: now
                "updated_at_ms" -> updatedAtMs = reader.nextLongOrNull() ?: now
                "title" -> title = reader.nextStringOrNull().orEmpty()
                "summary" -> summary = reader.nextStringOrNull()
                "tags" -> tags += reader.nextStringList(MAX_TAGS, MAX_TAG_CHARS)
                "tags_json" -> tags += decodeJsonArrayLegacy(reader.nextStringOrNull(), MAX_TAGS, MAX_TAG_CHARS)
                "mentions" -> mentions += reader.nextStringList(MAX_MENTIONS, MAX_MENTION_CHARS)
                "mentions_json" -> mentions += decodeJsonArrayLegacy(reader.nextStringOrNull(), MAX_MENTIONS, MAX_MENTION_CHARS)
                "embedding_b64" -> {
                    val b64 = reader.nextStringOrNull()
                    if (!b64.isNullOrBlank()) {
                        embeddingBytes = runCatching { decoder.decode(b64) }.getOrNull()
                            ?.takeIf { bytes ->
                                bytes.size == GeminiEmbedder.EMBEDDING_DIM * 4 && bytes.toFloatArray() != null
                            }
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        val parsedLink = classifyClipLink(rawUrl) as? ClipLinkStatus.Ready ?: return null
        val cleanTitle = title.trim().take(MAX_TITLE_CHARS).ifEmpty { "Saved ${parsedLink.kind.label}" }
        val cleanSummary = summary?.trim()?.take(MAX_SUMMARY_CHARS)?.takeIf { it.isNotEmpty() }
        val cleanTags = tags.asSequence()
            .map { it.trim().lowercase(Locale.US).trimStart('#').take(MAX_TAG_CHARS) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_TAGS)
            .toList()
        val cleanMentions = mentions.asSequence()
            .map { it.trim().take(MAX_MENTION_CHARS) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_MENTIONS)
            .toList()

        val hasSummary = cleanSummary != null
        val hasVector = hasSummary && embeddingBytes != null
        return ClipEntity(
            id = parsedLink.canonicalId,
            canonicalId = parsedLink.canonicalId,
            platform = parsedLink.platform.name,
            kind = parsedLink.kind.label,
            normalizedUrl = parsedLink.normalizedUrl,
            intakeStatus = if (hasSummary) ClipIntakeStatus.READY.name else ClipIntakeStatus.FAILED.name,
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
            title = cleanTitle,
            summary = cleanSummary,
            tagsJson = encodeStringList(cleanTags),
            mentionsJson = encodeStringList(cleanMentions),
            errorKind = if (hasSummary) null else DownloadErrorKind.UNKNOWN.name,
            errorMessage = if (hasSummary) null else MISSING_ANALYSIS_MESSAGE,
            retryActionLabel = if (hasSummary) null else "Retry now",
            embedding = if (hasVector) embeddingBytes else null,
            embeddingDim = if (hasVector) GeminiEmbedder.EMBEDDING_DIM else null,
            embeddingModel = if (hasVector) PENDING_EMBED_MODEL else null,
        )
    }

    private fun decodeJsonArrayLegacy(raw: String?, maxItems: Int, maxChars: Int): List<String> =
        if (raw.isNullOrBlank()) emptyList()
        else decodeStringList(raw).take(maxItems).map { it.take(maxChars) }

    private fun JsonReader.nextStringOrNull(): String? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.STRING -> nextString()
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextLongOrNull(): Long? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.NUMBER -> nextLong()
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextIntOrNull(): Int? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.NUMBER -> nextInt()
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextStringList(maxItems: Int, maxChars: Int): List<String> {
        if (peek() != JsonToken.BEGIN_ARRAY) {
            skipValue()
            return emptyList()
        }
        val out = mutableListOf<String>()
        beginArray()
        while (hasNext()) {
            val s = nextStringOrNull()?.trim()?.take(maxChars)
            if (!s.isNullOrEmpty() && out.size < maxItems) {
                out += s
            }
        }
        endArray()
        return out
    }

    private class CountingLimitInputStream(
        delegate: InputStream,
        private val limitBytes: Long,
    ) : FilterInputStream(delegate) {
        private var totalBytes = 0L

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) account(1L)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) account(count.toLong())
            return count
        }

        private fun account(bytes: Long) {
            totalBytes += bytes
            if (totalBytes > limitBytes) {
                error("Backup archive exceeds the 50 MB decompressed size limit.")
            }
        }
    }

    companion object {
        const val FORMAT_VERSION = 3
        const val ARCHIVE_ENTRY_NAME = "dumpyard_library.json"
        const val MAX_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L
        const val MAX_CLIPS = 100_000
        const val MAX_TITLE_CHARS = 300
        const val MAX_SUMMARY_CHARS = 5_000
        const val MAX_TAGS = 20
        const val MAX_TAG_CHARS = 60
        const val MAX_MENTIONS = 50
        const val MAX_MENTION_CHARS = 500
        const val MISSING_ANALYSIS_MESSAGE = "Imported without analysis. Tap Re-analyze."
        const val NEWER_VERSION_ERROR = "This backup was made by a newer version of dumpYard. Update the app to import it."
        private const val SNAPSHOT_PREFIX = "pre_import_"
        private const val MAX_SNAPSHOTS = 3
        private const val IMPORT_BATCH_SIZE = 200
        private const val PENDING_EMBED_MODEL = "__pending_backup_check__"

        internal fun entityToJson(
            entity: ClipEntity,
            encoder: Base64.Encoder = Base64.getEncoder(),
        ): JSONObject = JSONObject().apply {
            put("normalized_url", entity.normalizedUrl)
            put("created_at_ms", entity.createdAtMs)
            put("updated_at_ms", entity.updatedAtMs)
            put("title", entity.title)
            put("summary", entity.summary.orEmpty())
            put("tags", JSONArray(decodeStringList(entity.tagsJson)))
            put("mentions", JSONArray(decodeStringList(entity.mentionsJson)))
            val vec = entity.embedding
            if (vec != null &&
                entity.embeddingModel == GeminiEmbedder.EMBEDDING_MODEL &&
                entity.embeddingDim == GeminiEmbedder.EMBEDDING_DIM
            ) {
                put("embedding_b64", encoder.encodeToString(vec))
            }
        }
    }
}
