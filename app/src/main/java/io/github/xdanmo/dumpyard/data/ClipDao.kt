package io.github.xdanmo.dumpyard.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class TagRow(
    val id: String,
    val tagsJson: String,
)

data class EmbeddingRow(
    val id: String,
    val embedding: ByteArray,
    val embeddingDim: Int,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is EmbeddingRow && id == other.id && embeddingDim == other.embeddingDim && embedding.contentEquals(other.embedding))

    override fun hashCode(): Int = 31 * (31 * id.hashCode() + embedding.contentHashCode()) + embeddingDim
}

data class EmbedWorkRow(
    val id: String,
    val searchDocument: String,
)

@Dao
interface ClipDao {
    @Query(
        "SELECT id, canonicalId, platform, kind, normalizedUrl, intakeStatus, createdAtMs, updatedAtMs, title, summary, tagsJson, mentionsJson, errorKind, errorMessage, retryActionLabel, (embedding IS NOT NULL) AS hasEmbedding FROM clips ORDER BY createdAtMs DESC",
    )
    fun observeList(): Flow<List<ClipListRow>>

    @Query(
        "SELECT id, canonicalId, platform, kind, normalizedUrl, intakeStatus, createdAtMs, updatedAtMs, title, summary, tagsJson, mentionsJson, errorKind, errorMessage, retryActionLabel, (embedding IS NOT NULL) AS hasEmbedding FROM clips ORDER BY createdAtMs DESC",
    )
    suspend fun listListRows(): List<ClipListRow>

    @Query("SELECT * FROM clips ORDER BY createdAtMs DESC, id ASC LIMIT :limit OFFSET :offset")
    suspend fun listPaged(limit: Int, offset: Int): List<ClipEntity>

    @Query("SELECT id, tagsJson FROM clips")
    suspend fun listTagRows(): List<TagRow>

    @Query("SELECT * FROM clips WHERE tagsJson LIKE '%' || :tag || '%' COLLATE NOCASE")
    suspend fun findTagCandidates(tag: String): List<ClipEntity>

    @Query("SELECT id, embedding, embeddingDim FROM clips WHERE embedding IS NOT NULL AND embeddingDim IS NOT NULL")
    fun observeEmbeddingRows(): Flow<List<EmbeddingRow>>

    @Query("SELECT id, embedding, embeddingDim FROM clips WHERE embedding IS NOT NULL AND embeddingDim IS NOT NULL")
    suspend fun listEmbeddingRows(): List<EmbeddingRow>

    @Query("SELECT id, searchDocument FROM clips WHERE intakeStatus = 'READY' AND (embedding IS NULL OR embeddingDim != :dim OR embeddingModel IS NULL OR embeddingModel != :model) LIMIT :limit")
    suspend fun findMissingEmbeddings(model: String, dim: Int, limit: Int): List<EmbedWorkRow>

    @Query("UPDATE clips SET embeddingModel = :model WHERE embeddingModel = :pendingSentinel")
    suspend fun promotePendingEmbeddings(pendingSentinel: String, model: String)

    @Query("UPDATE clips SET embedding = NULL, embeddingDim = NULL, embeddingModel = NULL WHERE embeddingModel = :pendingSentinel")
    suspend fun clearPendingEmbeddings(pendingSentinel: String)

    @Query("DELETE FROM clips")
    suspend fun clearAll()

    @Query("SELECT * FROM clips WHERE canonicalId = :canonicalId LIMIT 1")
    suspend fun findByCanonicalId(canonicalId: String): ClipEntity?

    @Query("SELECT * FROM clips WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ClipEntity?

    @Query("SELECT id FROM clips WHERE intakeStatus IN (:statuses)")
    suspend fun findIdsByStatuses(statuses: List<String>): List<String>

    @Query("SELECT id FROM clips WHERE intakeStatus IN (:statuses) AND updatedAtMs < :staleBeforeMs")
    suspend fun findStaleIdsByStatuses(statuses: List<String>, staleBeforeMs: Long): List<String>

    @Query(
        "SELECT clips.id FROM clips JOIN clips_fts ON clips.rowid = clips_fts.docid WHERE clips_fts MATCH :ftsQuery LIMIT 200",
    )
    suspend fun searchFtsIds(ftsQuery: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ClipEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ClipEntity)

    @Update
    suspend fun updateAll(entities: List<ClipEntity>)

    @Transaction
    suspend fun updateById(id: String, transform: (ClipEntity) -> ClipEntity): ClipEntity? {
        val existing = findById(id) ?: return null
        val next = transform(existing)
        upsert(next)
        return next
    }

    @Transaction
    suspend fun restoreIfAbsent(entity: ClipEntity): Boolean {
        if (findByCanonicalId(entity.canonicalId) != null) return false
        return insert(entity) != -1L
    }

    @Transaction
    suspend fun deleteAndReturn(id: String): ClipEntity? {
        val existing = findById(id) ?: return null
        deleteById(id)
        return existing
    }

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("SELECT COUNT(*) FROM clips")
    suspend fun countAll(): Int
}
