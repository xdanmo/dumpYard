package io.github.xdanmo.dumpyard.ai

import io.github.xdanmo.dumpyard.data.normalizeL2
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

sealed interface EmbedBackfillResult {
    data class Ok(val vector: FloatArray) : EmbedBackfillResult {
        override fun equals(other: Any?): Boolean = this === other || (other is Ok && vector.contentEquals(other.vector))
        override fun hashCode(): Int = vector.contentHashCode()
    }
    data object QuotaOrRateLimited : EmbedBackfillResult
    data object AuthError : EmbedBackfillResult
    data object TransientFailure : EmbedBackfillResult
}

fun interface TextEmbedder {
    suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray?

    suspend fun embedForBackfill(text: String, apiKey: String): EmbedBackfillResult {
        val vec = embed(text, apiKey, isQuery = false)
        return if (vec != null) EmbedBackfillResult.Ok(vec) else EmbedBackfillResult.TransientFailure
    }
}

/** Generates compact 768-dim L2-normalized vectors via Gemini embedding API. */
class GeminiEmbedder internal constructor(
    private val transport: GeminiMediaTransport = HttpMediaTransport(),
    private val retryDelaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L),
) : TextEmbedder {

    constructor() : this(HttpMediaTransport())

    override suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray? =
        (embedInternal(text, apiKey, isQuery) as? EmbedBackfillResult.Ok)?.vector

    override suspend fun embedForBackfill(text: String, apiKey: String): EmbedBackfillResult =
        embedInternal(text, apiKey, isQuery = false)

    private suspend fun embedInternal(text: String, apiKey: String, isQuery: Boolean): EmbedBackfillResult =
        withContext(Dispatchers.IO) {
            val cleanText = text.trim().take(8_000)
            val key = apiKey.trim()
            if (cleanText.isEmpty() || validateKeyFormat(key) != null) return@withContext EmbedBackfillResult.AuthError

            val payload = JSONObject().apply {
                put("model", "models/$EMBEDDING_MODEL")
                put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", cleanText))))
                put("taskType", if (isQuery) "RETRIEVAL_QUERY" else "RETRIEVAL_DOCUMENT")
                put("outputDimensionality", EMBEDDING_DIM)
            }.toString()

            try {
                val resp = withTransientRetry(delaysMs = retryDelaysMs) {
                    transport.request(
                        url = "https://generativelanguage.googleapis.com/v1beta/models/$EMBEDDING_MODEL:embedContent",
                        method = "POST",
                        body = payload,
                        headers = mapOf(
                            "x-goog-api-key" to key,
                            "Content-Type" to "application/json",
                        ),
                    )
                }
                when (resp.statusCode) {
                    in 200..299 -> parseEmbeddingValues(resp.body)
                        ?.let { EmbedBackfillResult.Ok(it) }
                        ?: EmbedBackfillResult.TransientFailure
                    401, 403 -> EmbedBackfillResult.AuthError
                    429, 503 -> EmbedBackfillResult.QuotaOrRateLimited
                    else -> EmbedBackfillResult.TransientFailure
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AppDiagnostics.logError("Embedder", t, key)
                EmbedBackfillResult.TransientFailure
            }
        }

    companion object {
        const val EMBEDDING_MODEL = "gemini-embedding-001"
        const val EMBEDDING_DIM = 768
    }
}

internal fun parseEmbeddingValues(body: String): FloatArray? = runCatching {
    val values = JSONObject(body).getJSONObject("embedding").getJSONArray("values")
    if (values.length() == 0) return@runCatching null
    normalizeL2(FloatArray(values.length()) { idx -> values.getDouble(idx).toFloat() })
}.getOrNull()

fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size || a.isEmpty()) return 0f
    var dot = 0.0
    var normA = 0.0
    var normB = 0.0
    for (i in a.indices) {
        val av = a[i].toDouble()
        val bv = b[i].toDouble()
        dot += av * bv
        normA += av * av
        normB += bv * bv
    }
    val denom = sqrt(normA) * sqrt(normB)
    return if (denom <= 1e-12) 0f else (dot / denom).toFloat()
}
