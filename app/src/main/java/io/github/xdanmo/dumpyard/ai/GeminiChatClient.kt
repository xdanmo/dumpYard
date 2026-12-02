package io.github.xdanmo.dumpyard.ai

import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class RagChatReply(
    val answer: String,
    val citedClipIds: List<String>,
    val followUpSuggestions: List<String>,
)

fun interface LibraryChatClient {
    suspend fun answerQuestion(
        question: String,
        retrievedClips: List<SavedClip>,
        historySummary: String,
        apiKey: String,
        model: String,
    ): RagChatReply?
}

/** Synthesizes strictly grounded answers from retrieved saved clips (title, description, mentioned items, tags, video link). */
class GeminiChatClient internal constructor(
    private val transport: GeminiMediaTransport = HttpMediaTransport(),
    private val retryDelaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L),
) : LibraryChatClient {

    constructor() : this(HttpMediaTransport())

    override suspend fun answerQuestion(
        question: String,
        retrievedClips: List<SavedClip>,
        historySummary: String,
        apiKey: String,
        model: String,
    ): RagChatReply? = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        val cleanModel = model.trim().removePrefix("models/")
        if (retrievedClips.isEmpty() || validateKeyFormat(key) != null || validateModelName(cleanModel) != null) {
            return@withContext null
        }

        val payload = buildChatPayload(question, retrievedClips, historySummary)
        val encodedModel = URLEncoder.encode(cleanModel, Charsets.UTF_8.name())
        try {
            val resp = withTransientRetry(delaysMs = retryDelaysMs) {
                transport.request(
                    url = "https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent",
                    method = "POST",
                    body = payload,
                    headers = mapOf(
                        "x-goog-api-key" to key,
                        "Content-Type" to "application/json",
                    ),
                )
            }
            if (resp.statusCode !in 200..299) return@withContext null
            parseChatReply(resp.body, retrievedClips.map { it.id }.toSet())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppDiagnostics.logError("Chat", t, key)
            null
        }
    }
}

internal fun buildChatPayload(
    question: String,
    retrievedClips: List<SavedClip>,
    historySummary: String,
): String {
    val contextJson = JSONArray().apply {
        retrievedClips.forEach { clip ->
            put(
                JSONObject().apply {
                    put("id", clip.id)
                    put("title", clip.title)
                    put("description", clip.snippet.orEmpty())
                    put("mentioned_items", JSONArray(clip.mentions))
                    put("tags", JSONArray(clip.tags))
                    put("video_link", clip.sourceUrl.orEmpty())
                },
            )
        }
    }

    val schema = JSONObject().apply {
        put("type", "OBJECT")
        put(
            "properties",
            JSONObject()
                .put("answer", JSONObject().put("type", "STRING"))
                .put("cited_clip_ids", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING")))
                .put("follow_ups", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING"))),
        )
        put("required", JSONArray(listOf("answer", "cited_clip_ids", "follow_ups")))
    }

    val userPrompt = buildString {
        if (historySummary.isNotBlank()) {
            appendLine("Recent conversation:")
            appendLine(historySummary.trim())
            appendLine()
        }
        appendLine("Saved clips context JSON:")
        appendLine(contextJson.toString())
        appendLine()
        append("User question: $question")
    }

    return JSONObject().apply {
        put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", userPrompt)),
                ),
            ),
        )
        put(
            "systemInstruction",
            JSONObject().put(
                "parts",
                JSONArray().put(
                    JSONObject().put(
                        "text",
                        "Answer strictly using ONLY the provided saved clips JSON. Cite exact clip IDs in cited_clip_ids. Never invent apps, URLs, or facts outside the context. If multiple saved clips might fit a vague memory, list the candidates and ask a concise follow-up. If none fit, say so directly.",
                    ),
                ),
            ),
        )
        put(
            "generationConfig",
            JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", schema),
        )
    }.toString()
}

internal fun parseChatReply(responseBody: String, validIds: Set<String>): RagChatReply? = runCatching {
    val text = extractCandidateText(responseBody)
    if (text.isBlank()) return@runCatching null
    val obj = JSONObject(text)
    val answer = obj.optString("answer").trim()
    if (answer.isEmpty()) return@runCatching null
    val citedArr = obj.optJSONArray("cited_clip_ids")
    val cited = if (citedArr != null) {
        List(citedArr.length()) { citedArr.optString(it).trim() }.filter { it in validIds }.distinct()
    } else {
        emptyList()
    }
    val followArr = obj.optJSONArray("follow_ups")
    val followUps = if (followArr != null) {
        List(followArr.length()) { followArr.optString(it).trim() }.filter { it.isNotEmpty() }.distinct().take(3)
    } else {
        emptyList()
    }
    RagChatReply(answer = answer, citedClipIds = cited, followUpSuggestions = followUps)
}.getOrNull()
