package io.github.xdanmo.dumpyard.data

import io.github.xdanmo.dumpyard.ai.GeminiEmbedder
import io.github.xdanmo.dumpyard.ai.GeminiVideoAnalysis
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

data class ClipEditDraft(
    val title: String,
    val summary: String,
    val mentions: List<String>,
    val tags: List<String>,
)

/** Room-backed store persisting canonical source URL, title, description, mentioned items, tags, and search vectors. */
class ClipRepository(
    private val dao: ClipDao,
    private val txRunner: TxRunner? = null,
) {
    val clipsFlow: Flow<List<SavedClip>> = dao.observeList()
        .map { rows -> rows.map(ClipListRow::toSavedClip) }

    suspend fun listAllClips(): List<SavedClip> = dao.listListRows().map(ClipListRow::toSavedClip)

    suspend fun listAllTagCounts(): List<Pair<String, Int>> =
        dao.listTagRows()
            .asSequence()
            .flatMap { decodeStringList(it.tagsJson).asSequence() }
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

    /** Restores a full previously removed [ClipEntity] unchanged if its canonical ID is absent. */
    suspend fun restoreEntity(entity: ClipEntity): Boolean =
        dao.restoreIfAbsent(entity.copy(searchDocument = entity.buildSearchDocument()))

    /** Deletes a clip and returns the full deleted [ClipEntity] so Undo can restore every column. */
    suspend fun removeClip(clip: SavedClip): ClipEntity? = dao.deleteAndReturn(clip.id)

    suspend fun topExistingTags(limit: Int = 50): List<String> =
        listAllTagCounts().take(limit).map { it.first }

    suspend fun listAllEmbeddings(): Map<String, FloatArray> =
        dao.listEmbeddingRows().mapNotNull { row ->
            row.embedding.toFloatArray()?.let { row.id to it }
        }.toMap()

    suspend fun findMissingEmbeddingWork(
        model: String = GeminiEmbedder.EMBEDDING_MODEL,
        dim: Int = GeminiEmbedder.EMBEDDING_DIM,
        limit: Int = 20,
    ): List<EmbedWorkRow> = dao.findMissingEmbeddings(model, dim, limit)

    suspend fun searchFtsIds(rawQuery: String, matchAny: Boolean = false): List<String> {
        val tokens = rawQuery.trim()
            .lowercase(Locale.US)
            .split(Regex("[^\\p{L}\\p{N}_]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return emptyList()
        val sep = if (matchAny && tokens.size > 1) " OR " else " "
        val ftsQuery = tokens.joinToString(sep) { "${it}*" }
        return runCatchingCancellable { dao.searchFtsIds(ftsQuery) }
            .onFailure { AppDiagnostics.logError("SearchFts", it) }
            .getOrDefault(emptyList())
    }

    suspend fun findPendingRecoveryIds(includeQuota: Boolean = false, staleBeforeMs: Long? = null): List<String> {
        val active = buildList {
            add(ClipIntakeStatus.QUEUED.name)
            add(ClipIntakeStatus.DOWNLOADING.name)
            add(ClipIntakeStatus.ANALYZING.name)
            add(ClipIntakeStatus.INDEXING.name)
            if (includeQuota) add(ClipIntakeStatus.WAITING_QUOTA.name)
        }
        return if (staleBeforeMs != null) {
            dao.findStaleIdsByStatuses(active, staleBeforeMs)
        } else {
            dao.findIdsByStatuses(active)
        }
    }

    suspend fun findQueuedIds(): List<String> =
        dao.findIdsByStatuses(listOf(ClipIntakeStatus.QUEUED.name))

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
        embeddingModel: String = GeminiEmbedder.EMBEDDING_MODEL,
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
                embedding = embedding?.toBlob() ?: existing.embedding,
                embeddingDim = embedding?.size ?: existing.embeddingDim,
                embeddingModel = if (embedding != null) embeddingModel else existing.embeddingModel,
            )
            updated.copy(searchDocument = updated.buildSearchDocument())
        }
    }

    suspend fun updateEmbedding(
        id: String,
        embedding: FloatArray,
        embeddingModel: String = GeminiEmbedder.EMBEDDING_MODEL,
    ) {
        dao.updateById(id) { existing ->
            existing.copy(
                embedding = embedding.toBlob(),
                embeddingDim = embedding.size,
                embeddingModel = embeddingModel,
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
                embedding = null,
                embeddingDim = null,
                embeddingModel = null,
            )
            updated.copy(searchDocument = updated.buildSearchDocument())
        }
    }

    suspend fun mergeTagAcrossClips(sourceTag: String, targetTag: String): Int =
        transformTagAcrossClips(sourceTag, targetTag.trim().lowercase().trimStart('#').takeIf { it.isNotEmpty() })

    suspend fun deleteTagAcrossClips(tag: String): Int =
        transformTagAcrossClips(tag, replacement = null)

    suspend fun countClips(): Int = dao.countAll()

    fun observeEmbeddingRows(): Flow<List<EmbeddingRow>> = dao.observeEmbeddingRows()

    suspend fun listExportableBatch(limit: Int, offset: Int): List<ClipEntity> =
        dao.listPaged(limit, offset)

    suspend fun finalizeBackupEmbeddings(pendingSentinel: String, compatible: Boolean, model: String) {
        if (compatible) {
            dao.promotePendingEmbeddings(pendingSentinel, model)
        } else {
            dao.clearPendingEmbeddings(pendingSentinel)
        }
    }

    suspend fun clearAllClips() {
        dao.clearAll()
    }

    suspend fun <T> withTransaction(block: suspend () -> T): T = txRunner?.run(block) ?: block()

    suspend fun importEntities(entities: List<ClipEntity>): Pair<Int, Int> {
        val block: suspend () -> Pair<Int, Int> = {
            var imported = 0
            var skipped = 0
            entities.forEach { raw ->
                if (raw.canonicalId.isBlank() || raw.normalizedUrl.isBlank()) {
                    skipped += 1
                } else {
                    val clean = raw.copy(
                        id = raw.canonicalId,
                        searchDocument = raw.buildSearchDocument(),
                    )
                    if (dao.insert(clean) != -1L) imported += 1 else skipped += 1
                }
            }
            imported to skipped
        }
        return txRunner?.run(block) ?: block()
    }

    internal suspend fun transformTagAcrossClips(
        targetTag: String,
        replacement: String?,
        afterEachBatchHook: (() -> Unit)? = null,
    ): Int {
        val cleanTarget = targetTag.trim().lowercase().trimStart('#')
        if (cleanTarget.isEmpty() || cleanTarget == replacement) return 0
        val block: suspend () -> Int = {
            val now = System.currentTimeMillis()
            val modified = dao.findTagCandidates(cleanTarget).mapNotNull { row ->
                val tags = decodeStringList(row.tagsJson)
                if (tags.none { it.equals(cleanTarget, ignoreCase = true) }) {
                    null
                } else {
                    val updatedTags = tags.flatMap { tag ->
                        if (tag.equals(cleanTarget, ignoreCase = true)) listOfNotNull(replacement) else listOf(tag)
                    }.map { it.lowercase() }.distinct()
                    val next = row.copy(
                        tagsJson = encodeStringList(updatedTags),
                        updatedAtMs = now,
                        embedding = null,
                        embeddingDim = null,
                        embeddingModel = null,
                    )
                    next.copy(searchDocument = next.buildSearchDocument())
                }
            }
            if (modified.isNotEmpty()) {
                dao.updateAll(modified)
                afterEachBatchHook?.invoke()
            }
            modified.size
        }
        return txRunner?.run(block) ?: block()
    }
}
