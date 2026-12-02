package io.github.xdanmo.dumpyard.data

import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.library.PREVIEW_LIBRARY_CLIPS
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

data class ClipEditDraft(
    val title: String,
    val summary: String,
    val mentions: List<String>,
    val tags: List<String>,
)

/** Room-backed store persisting strictly canonical source URL, title, description, mentioned items, tags, and search vectors. */
class ClipRepository(
    private val dao: ClipDao,
    private val preferences: AppPreferences,
) {
    val clipsFlow: Flow<List<SavedClip>> = dao.observeListRows()
        .onStart { ensurePreviewSamplesSeeded() }
        .map { rows -> rows.map(ClipListRow::toSavedClip) }

    suspend fun ensurePreviewSamplesSeeded() {
        if (preferences.samplesSeeded) return
        if (dao.countAll() == 0) {
            val baseTime = System.currentTimeMillis() - 10_000_000L
            dao.insertAllIgnore(
                PREVIEW_LIBRARY_CLIPS.mapIndexed { idx, clip ->
                    val base = clip.toEntity().copy(
                        canonicalId = "sample:${clip.id}",
                        intakeStatus = if (clip.isAnalyzing) ClipIntakeStatus.QUEUED.name else ClipIntakeStatus.SAMPLE.name,
                        createdAtMs = baseTime - idx * 60_000L,
                        updatedAtMs = baseTime,
                        sampleDateLabel = clip.timeLabel,
                        isSample = true,
                    )
                    base.copy(searchDocument = base.buildSearchDocument())
                },
            )
        }
        preferences.markSamplesSeeded()
    }

    suspend fun listAllClips(): List<SavedClip> = dao.listListRows().map(ClipListRow::toSavedClip)

    suspend fun listAllTagCounts(): List<Pair<String, Int>> =
        dao.listAllTagsJson()
            .asSequence()
            .flatMap { decodeStringList(it).asSequence() }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }

    suspend fun findByCanonicalId(canonicalId: String): SavedClip? =
        dao.findByCanonicalId(canonicalId)?.toSavedClip()

    suspend fun findEntityById(id: String): ClipEntity? = dao.findById(id)

    suspend fun insertNewSave(entity: ClipEntity): Boolean =
        dao.insert(entity.copy(searchDocument = entity.buildSearchDocument())) != -1L

    suspend fun restoreClip(clip: SavedClip) {
        val base = clip.toEntity().copy(
            createdAtMs = if (clip.createdAtMs > 0L) clip.createdAtMs else System.currentTimeMillis(),
            updatedAtMs = System.currentTimeMillis(),
        )
        dao.restoreIfAbsent(base.copy(searchDocument = base.buildSearchDocument()))
    }

    suspend fun removeClip(clip: SavedClip): Boolean = dao.deleteById(clip.id) > 0

    suspend fun topExistingTags(limit: Int = 50): List<String> =
        dao.listNonSampleTagsJson()
            .asSequence()
            .flatMap { decodeStringList(it).asSequence() }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }

    suspend fun listAllEmbeddings(): Map<String, FloatArray> =
        dao.listEmbeddingRows().mapNotNull { row ->
            decodeEmbedding(row.embeddingText)?.let { row.id to it }
        }.toMap()

    suspend fun searchFtsIds(rawQuery: String): List<String> {
        val tokens = rawQuery.trim()
            .split(Regex("[^\\p{L}\\p{N}_]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return emptyList()
        val ftsQuery = tokens.joinToString(" ") { "${it}*" }
        return runCatchingCancellable { dao.searchFtsIds(ftsQuery) }
            .onFailure { AppDiagnostics.logError("SearchFts", it) }
            .getOrDefault(emptyList())
    }

    suspend fun findPendingRecoveryIds(includeQuota: Boolean = false): List<String> {
        val active = buildList {
            add(ClipIntakeStatus.QUEUED.name)
            add(ClipIntakeStatus.DOWNLOADING.name)
            add(ClipIntakeStatus.ANALYZING.name)
            add(ClipIntakeStatus.INDEXING.name)
            if (includeQuota) add(ClipIntakeStatus.WAITING_QUOTA.name)
        }
        return dao.findNonSampleIdsByStatuses(active)
    }

    suspend fun findRetryableFailedIds(): List<String> =
        dao.findIdsByStatuses(listOf(ClipIntakeStatus.FAILED.name, ClipIntakeStatus.WAITING_QUOTA.name))

    suspend fun markStatus(
        id: String,
        status: ClipIntakeStatus,
        errorKind: DownloadErrorKind? = null,
        errorMessage: String? = null,
        retryActionLabel: String? = null,
    ) {
        dao.updateById(id) { existing ->
            val updated = existing.copy(
                intakeStatus = status.name,
                updatedAtMs = System.currentTimeMillis(),
                errorKind = errorKind?.name,
                errorMessage = errorMessage,
                retryActionLabel = retryActionLabel,
            )
            updated.copy(searchDocument = updated.buildSearchDocument())
        }
    }

    suspend fun saveAnalysisResult(
        id: String,
        analysis: GeminiVideoAnalysis,
        embedding: FloatArray? = null,
    ) {
        dao.updateById(id) { existing ->
            val updated = existing.copy(
                title = analysis.title.ifBlank { existing.title },
                summary = analysis.summary,
                mentionsJson = encodeStringList(analysis.mentions),
                tagsJson = encodeStringList(analysis.tags),
                intakeStatus = ClipIntakeStatus.READY.name,
                updatedAtMs = System.currentTimeMillis(),
                errorKind = null,
                errorMessage = null,
                retryActionLabel = null,
                embeddingText = embedding?.let(::encodeEmbedding) ?: existing.embeddingText,
            )
            updated.copy(searchDocument = updated.buildSearchDocument())
        }
    }

    suspend fun updateEmbedding(id: String, embedding: FloatArray) {
        dao.updateById(id) { existing ->
            existing.copy(
                embeddingText = encodeEmbedding(embedding),
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    suspend fun updateClipDetails(id: String, draft: ClipEditDraft): ClipEntity? {
        val cleanTags = draft.tags.map { it.trim().lowercase().trimStart('#') }.filter { it.isNotEmpty() }.distinct()
        val cleanMentions = draft.mentions.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return dao.updateById(id) { existing ->
            val updated = existing.copy(
                title = draft.title.trim().ifEmpty { existing.title },
                summary = draft.summary.trim().ifEmpty { null },
                mentionsJson = encodeStringList(cleanMentions),
                tagsJson = encodeStringList(cleanTags),
                updatedAtMs = System.currentTimeMillis(),
                embeddingText = null,
            )
            updated.copy(searchDocument = updated.buildSearchDocument())
        }
    }

    suspend fun mergeTagAcrossClips(sourceTag: String, targetTag: String): Int =
        transformTagAcrossClips(sourceTag, targetTag.trim().lowercase().trimStart('#').takeIf { it.isNotEmpty() })

    suspend fun deleteTagAcrossClips(tag: String): Int =
        transformTagAcrossClips(tag, replacement = null)

    suspend fun listExportableEntities(): List<ClipEntity> =
        dao.listAll().filterNot { it.isSample }

    suspend fun importEntities(entities: List<ClipEntity>): Pair<Int, Int> {
        var imported = 0
        var skipped = 0
        entities.forEach { raw ->
            if (raw.canonicalId.isBlank() || raw.normalizedUrl.isBlank()) {
                skipped += 1
                return@forEach
            }
            val clean = raw.copy(
                id = raw.canonicalId,
                isSample = false,
                searchDocument = raw.buildSearchDocument(),
            )
            if (dao.insert(clean) != -1L) imported += 1 else skipped += 1
        }
        return imported to skipped
    }

    private suspend fun transformTagAcrossClips(targetTag: String, replacement: String?): Int {
        val cleanTarget = targetTag.trim().lowercase().trimStart('#')
        if (cleanTarget.isEmpty()) return 0
        val now = System.currentTimeMillis()
        return dao.updateMatching { row ->
            val tags = decodeStringList(row.tagsJson)
            if (tags.none { it.equals(cleanTarget, ignoreCase = true) }) {
                null
            } else {
                val updatedTags = tags.flatMap { tag ->
                    if (tag.equals(cleanTarget, ignoreCase = true)) listOfNotNull(replacement) else listOf(tag)
                }.map { it.lowercase() }.distinct()
                val next = row.copy(tagsJson = encodeStringList(updatedTags), updatedAtMs = now, embeddingText = null)
                next.copy(searchDocument = next.buildSearchDocument())
            }
        }
    }
}
