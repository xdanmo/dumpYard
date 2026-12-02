package com.example.dumpyard.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ClipDao {
    @Query("SELECT * FROM clips ORDER BY isSample ASC, createdAtMs DESC")
    fun observeAll(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips ORDER BY isSample ASC, createdAtMs DESC")
    suspend fun listAll(): List<ClipEntity>

    @Query("SELECT * FROM clips WHERE canonicalId = :canonicalId LIMIT 1")
    suspend fun findByCanonicalId(canonicalId: String): ClipEntity?

    @Query("SELECT * FROM clips WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ClipEntity?

    @Query("SELECT * FROM clips WHERE intakeStatus IN (:statuses)")
    suspend fun findByStatuses(statuses: List<String>): List<ClipEntity>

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

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("SELECT COUNT(*) FROM clips")
    suspend fun countAll(): Int
}
