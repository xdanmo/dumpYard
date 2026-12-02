package io.github.xdanmo.dumpyard.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class ClipEmbeddingRow(
    val id: String,
    val embeddingText: String,
)

@Dao
interface ClipDao {
    @Query(
        "SELECT id, canonicalId, platform, kind, normalizedUrl, intakeStatus, createdAtMs, updatedAtMs, title, summary, tagsJson, mentionsJson, errorKind, errorMessage, retryActionLabel, sampleDateLabel, isSample FROM clips ORDER BY isSample ASC, createdAtMs DESC",
    )
    fun observeListRows(): Flow<List<ClipListRow>>

    @Query(
        "SELECT id, canonicalId, platform, kind, normalizedUrl, intakeStatus, createdAtMs, updatedAtMs, title, summary, tagsJson, mentionsJson, errorKind, errorMessage, retryActionLabel, sampleDateLabel, isSample FROM clips ORDER BY isSample ASC, createdAtMs DESC",
    )
    suspend fun listListRows(): List<ClipListRow>

    @Query("SELECT * FROM clips ORDER BY isSample ASC, createdAtMs DESC")
    suspend fun listAll(): List<ClipEntity>

    @Query("SELECT tagsJson FROM clips WHERE isSample = 0")
    suspend fun listNonSampleTagsJson(): List<String>

    @Query("SELECT tagsJson FROM clips")
    suspend fun listAllTagsJson(): List<String>

    @Query("SELECT id, embeddingText FROM clips WHERE embeddingText IS NOT NULL AND embeddingText != ''")
    suspend fun listEmbeddingRows(): List<ClipEmbeddingRow>

    @Query("SELECT * FROM clips WHERE canonicalId = :canonicalId LIMIT 1")
    suspend fun findByCanonicalId(canonicalId: String): ClipEntity?

    @Query("SELECT * FROM clips WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ClipEntity?

    @Query("SELECT id FROM clips WHERE intakeStatus IN (:statuses) AND isSample = 0")
    suspend fun findNonSampleIdsByStatuses(statuses: List<String>): List<String>

    @Query("SELECT id FROM clips WHERE intakeStatus IN (:statuses)")
    suspend fun findIdsByStatuses(statuses: List<String>): List<String>

    @Query(
        "SELECT clips.id FROM clips JOIN clips_fts ON clips.rowid = clips_fts.docid WHERE clips_fts MATCH :ftsQuery",
    )
    suspend fun searchFtsIds(ftsQuery: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ClipEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ClipEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(entities: List<ClipEntity>)

    @Transaction
    suspend fun updateById(id: String, transform: (ClipEntity) -> ClipEntity): ClipEntity? {
        val existing = findById(id) ?: return null
        val next = transform(existing)
        upsert(next)
        return next
    }

    @Transaction
    suspend fun updateMatching(transform: (ClipEntity) -> ClipEntity?): Int {
        var changed = 0
        listAll().forEach { row ->
            val next = transform(row) ?: return@forEach
            upsert(next)
            changed += 1
        }
        return changed
    }

    @Transaction
    suspend fun restoreIfAbsent(entity: ClipEntity) {
        if (findByCanonicalId(entity.canonicalId) == null) {
            insert(entity)
        }
    }

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("SELECT COUNT(*) FROM clips")
    suspend fun countAll(): Int
}
