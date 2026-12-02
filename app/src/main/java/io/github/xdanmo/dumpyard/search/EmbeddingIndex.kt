package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.ai.cosineSimilarity
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.data.toFloatArray
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Maintains an in-memory map of clip ID -> normalized FloatArray decoded once off the UI thread.
 * Queries read the snapshot without hitting SQLite per keystroke.
 */
class EmbeddingIndex(
    repository: ClipRepository,
    scope: CoroutineScope,
    decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val vectors: StateFlow<Map<String, FloatArray>> = repository.observeEmbeddingRows()
        .map { rows ->
            buildMap(rows.size) {
                rows.forEach { row ->
                    val vec = row.embedding.toFloatArray()
                    if (vec != null && vec.size == row.embeddingDim) {
                        put(row.id, vec)
                    }
                }
            }
        }
        .flowOn(decodeDispatcher)
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun findSimilar(
        clipId: String,
        minSimilarity: Float = SearchThresholds.SIMILAR_SHEET_THRESHOLD,
        limit: Int = 3,
    ): List<String> {
        val current = vectors.value
        val target = current[clipId] ?: return emptyList()
        return rankSimilarVectors(target, current, excludeId = clipId, minSimilarity = minSimilarity, limit = limit)
    }

    fun findClosestDuplicate(
        clipId: String,
        vector: FloatArray,
        minSimilarity: Float = SearchThresholds.NEAR_DUPLICATE_NOTIFY_THRESHOLD,
    ): String? {
        val current = vectors.value
        return rankSimilarVectors(vector, current, excludeId = clipId, minSimilarity = minSimilarity, limit = 1)
            .firstOrNull()
    }
}

internal fun rankSimilarVectors(
    targetVector: FloatArray,
    vectors: Map<String, FloatArray>,
    excludeId: String? = null,
    minSimilarity: Float,
    limit: Int,
): List<String> = vectors.entries.asSequence()
    .filter { (id, _) -> id != excludeId }
    .map { (id, vec) -> id to dotOrCosine(targetVector, vec) }
    .filter { (_, sim) -> sim >= minSimilarity }
    .sortedByDescending { (_, sim) -> sim }
    .take(limit)
    .map { (id, _) -> id }
    .toList()

internal fun dotOrCosine(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size || a.isEmpty()) return 0f
    // Stored vectors from GeminiEmbedder are L2-normalized, making dot == cosine; still clamp cleanly.
    return cosineSimilarity(a, b)
}
