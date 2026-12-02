package io.github.xdanmo.dumpyard.backup

import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.WorkScheduler
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupExportResult(
    val clipCount: Int,
)

data class BackupImportResult(
    val importedCount: Int,
    val skippedCount: Int,
)

/** Exports and imports strictly clip links + title/description/mentioned_items/tags (never API keys or cookies). */
class BackupManager(
    private val repository: ClipRepository,
    private val intakeManager: ClipIntakeManager? = null,
    private val workScheduler: WorkScheduler? = null,
) {
    suspend fun exportToZip(output: OutputStream): BackupExportResult = withContext(Dispatchers.IO) {
        val clips = repository.listExportableEntities()
        val root = JSONObject().apply {
            put("format_version", FORMAT_VERSION)
            put("exported_at_ms", System.currentTimeMillis())
            put("clips", JSONArray().apply {
                clips.forEach { put(entityToJson(it)) }
            })
        }
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(ARCHIVE_ENTRY_NAME))
            zip.write(root.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        AppDiagnostics.log("Backup", "Exported ${clips.size} clips (no keys/cookies)")
        BackupExportResult(clipCount = clips.size)
    }

    suspend fun importFromZip(input: InputStream): BackupImportResult = withContext(Dispatchers.IO) {
        val jsonText = ZipInputStream(input).use { zip ->
            var matched: String? = null
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                    matched = zip.bufferedReader(Charsets.UTF_8).readText()
                    break
                }
                entry = zip.nextEntry
            }
            matched ?: error("Backup zip did not contain $ARCHIVE_ENTRY_NAME")
        }

        val root = JSONObject(jsonText)
        val clipsArr = root.optJSONArray("clips") ?: JSONArray()
        val entities = buildList {
            for (i in 0 until clipsArr.length()) {
                val obj = clipsArr.optJSONObject(i) ?: continue
                jsonToEntity(obj)?.let { add(it) }
            }
        }
        val (imported, skipped) = repository.importEntities(entities)
        runCatchingCancellable {
            intakeManager?.resumePendingJobs()
            workScheduler?.enqueueEmbeddingBackfill()
        }.onFailure { AppDiagnostics.logError("BackupPostImport", it) }
        AppDiagnostics.log("Backup", "Imported $imported clips ($skipped duplicates skipped)")
        BackupImportResult(importedCount = imported, skippedCount = skipped)
    }

    companion object {
        const val FORMAT_VERSION = 2
        const val ARCHIVE_ENTRY_NAME = "dumpyard_library.json"

        internal fun entityToJson(entity: ClipEntity): JSONObject = JSONObject().apply {
            put("id", entity.id)
            put("canonical_id", entity.canonicalId)
            put("platform", entity.platform)
            put("kind", entity.kind)
            put("normalized_url", entity.normalizedUrl)
            put("intake_status", entity.intakeStatus)
            put("created_at_ms", entity.createdAtMs)
            put("updated_at_ms", entity.updatedAtMs)
            put("title", entity.title)
            put("summary", entity.summary.orEmpty())
            put("tags_json", entity.tagsJson)
            put("mentions_json", entity.mentionsJson)
        }

        internal fun jsonToEntity(obj: JSONObject): ClipEntity? {
            val canonicalId = obj.optString("canonical_id").trim()
            val normalizedUrl = obj.optString("normalized_url").trim()
            if (canonicalId.isEmpty() || normalizedUrl.isEmpty()) return null
            val rawStatus = obj.optString("intake_status", ClipIntakeStatus.READY.name)
            val normalizedStatus = if (rawStatus in TRANSIENT_STATUSES) {
                ClipIntakeStatus.QUEUED.name
            } else {
                rawStatus.ifBlank { ClipIntakeStatus.READY.name }
            }
            return ClipEntity(
                id = canonicalId,
                canonicalId = canonicalId,
                platform = obj.optString("platform", "INSTAGRAM"),
                kind = obj.optString("kind", "Reel"),
                normalizedUrl = normalizedUrl,
                intakeStatus = normalizedStatus,
                createdAtMs = obj.optLong("created_at_ms", System.currentTimeMillis()),
                updatedAtMs = obj.optLong("updated_at_ms", System.currentTimeMillis()),
                title = obj.optString("title", "Imported clip"),
                summary = obj.optString("summary").takeIf { it.isNotBlank() },
                tagsJson = obj.optString("tags_json", "[]"),
                mentionsJson = obj.optString("mentions_json", "[]"),
            )
        }

        private val TRANSIENT_STATUSES = setOf(
            ClipIntakeStatus.QUEUED.name,
            ClipIntakeStatus.DOWNLOADING.name,
            ClipIntakeStatus.ANALYZING.name,
            ClipIntakeStatus.INDEXING.name,
        )
    }
}
