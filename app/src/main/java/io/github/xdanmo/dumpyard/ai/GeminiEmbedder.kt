package io.github.xdanmo.dumpyard.ai

import io.github.xdanmo.dumpyard.data.normalizeL2
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

fun interface TextEmbedder {
    suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray?
}

/** Generates compact dense vectors via Gemini embedding API, failing softly offline so keyword search keeps working. */
class GeminiEmbedder internal constructor(
    private val transport: GeminiMediaTransport = HttpMediaTransport(),
) : TextEmbedder {

    constructor() : this(HttpMediaTransport())

    override suspend fun embed(text: String, apiKey: String, isQuery: Boolean): FloatArray? =
        withContext(Dispatchers.IO) {
            val cleanText = text.trim().take(8_000)
            val key = apiKey.trim()
            if (cleanText.isEmpty() || validateKeyFormat(key) != null) return@withContext null

            val payload = JSONObject().apply {
                put("model", "models/$EMBEDDING_MODEL")
                put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", cleanText))))
                put("taskType", if (isQuery) "RETRIEVAL_QUERY" else "RETRIEVAL_DOCUMENT")
                put("outputDimensionality", EMBEDDING_DIM)
            }.toString()

            try {
                val resp = transport.request(
                    url = "https://generativelanguage.googleapis.com/v1beta/models/$EMBEDDING_MODEL:embedContent",
                    method = "POST",
                    body = payload,
                    headers = mapOf(
                        "x-goog-api-key" to key,
                        "Content-Type" to "application/json",
                    ),
                )
                if (resp.statusCode !in 200..299) return@withContext null
                parseEmbeddingValues(resp.body)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AppDiagnostics.logError("Embedder", t, key)
                null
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
