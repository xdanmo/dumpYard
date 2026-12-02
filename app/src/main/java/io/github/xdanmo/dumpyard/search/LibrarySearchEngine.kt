package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.ai.LibraryChatClient
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.ai.cosineSimilarity
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.library.answerFromLibrary
import io.github.xdanmo.dumpyard.library.searchClips
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.settings.AppPreferences

data class AskAnswerResult(
    val answer: String,
    val citedClips: List<SavedClip>,
    val suggestions: List<String>,
    val usedGemini: Boolean,
)

/** Hybrid search & grounded RAG coordinator using title, description, mentioned items, tags, and video link. */
class LibrarySearchEngine(
    private val repository: ClipRepository,
    private val embedder: TextEmbedder,
    private val chatClient: LibraryChatClient,
    private val preferences: AppPreferences,
    private val networkStatus: NetworkStatusProvider,
) {
    suspend fun hybridSearch(
        clips: List<SavedClip>,
        rawQuery: String,
        limit: Int = 20,
    ): List<SavedClip> {
        val query = rawQuery.trim()
        val searchable = clips.filterNot { it.isAnalyzing }
        if (query.isEmpty()) return searchable

        val ftsIds = repository.searchFtsIds(query)
        val exactMatches = searchClips(searchable, query)
        val embeddings = repository.listAllEmbeddings()
        val semanticRankedIds = if (embeddings.isNotEmpty() && networkStatus.isOnline()) {
            val apiKey = preferences.readKeyForRequest()
            val queryVec = if (!apiKey.isNullOrBlank()) embedder.embed(query, apiKey, isQuery = true) else null
            if (queryVec != null) {
                embeddings.entries
                    .map { (id, vec) -> id to cosineSimilarity(queryVec, vec) }
                    .filter { (_, sim) -> sim >= SEMANTIC_THRESHOLD }
                    .sortedByDescending { (_, sim) -> sim }
                    .map { (id, _) -> id }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        val fusedIds = fuseHybridRanks(
            exactIds = exactMatches.map { it.clip.id },
            ftsIds = ftsIds,
            semanticIds = semanticRankedIds,
            strongExactIds = exactMatches.filter { it.matchedInTitle || it.subline.startsWith("Mentioned:") }.map { it.clip.id }.toSet(),
        )
        val byId = searchable.associateBy { it.id }
        return fusedIds.mapNotNull { byId[it] }.take(limit)
    }

    suspend fun askQuestion(
        clips: List<SavedClip>,
        question: String,
        historySummary: String = "",
        contextClip: SavedClip? = null,
    ): AskAnswerResult {
        val cleanQuestion = question.trim()
        if (cleanQuestion.isEmpty()) {
            return AskAnswerResult(
                answer = "Ask a question about anything you saved.",
                citedClips = emptyList(),
                suggestions = emptyList(),
                usedGemini = false,
            )
        }

        val retrieved = buildList {
            hybridSearch(clips, cleanQuestion, limit = MAX_RAG_CLIPS).forEach { add(it) }
            if (contextClip != null && none { it.id == contextClip.id }) {
                add(0, contextClip)
            }
        }.take(MAX_RAG_CLIPS)

        val apiKey = preferences.readKeyForRequest()
        if (!apiKey.isNullOrBlank() && networkStatus.isOnline() && retrieved.isNotEmpty()) {
            val geminiReply = chatClient.answerQuestion(
                question = cleanQuestion,
                retrievedClips = retrieved,
                historySummary = historySummary,
                apiKey = apiKey,
                model = preferences.modelName.value,
            )
            if (geminiReply != null) {
                val cited = geminiReply.citedClipIds
                    .mapNotNull { id -> retrieved.firstOrNull { it.id == id } }
                return AskAnswerResult(
                    answer = geminiReply.answer,
                    citedClips = cited,
                    suggestions = geminiReply.followUpSuggestions,
                    usedGemini = true,
                )
            }
        }

        val (localReply, localSource) = answerFromLibrary(clips, cleanQuestion, contextClip)
        val chips = if (localSource != null && !localSource.sourceUrl.isNullOrBlank() &&
            !cleanQuestion.contains("link", ignoreCase = true)
        ) {
            listOf("Show the link")
        } else {
            emptyList()
        }
        return AskAnswerResult(
            answer = localReply,
            citedClips = listOfNotNull(localSource),
            suggestions = chips,
            usedGemini = false,
        )
    }

    companion object {
        private const val SEMANTIC_THRESHOLD = 0.25f
        private const val MAX_RAG_CLIPS = 5
    }
}

/** Reciprocal Rank Fusion keeping exact keyword hits ahead of pure semantic matches. */
internal fun fuseHybridRanks(
    exactIds: List<String>,
    ftsIds: List<String>,
    semanticIds: List<String>,
    strongExactIds: Set<String> = emptySet(),
): List<String> {
    val scores = LinkedHashMap<String, Double>()
    val k = 60.0

    exactIds.forEachIndexed { idx, id ->
        val bonus = if (id in strongExactIds) 0.05 else 0.015
        scores[id] = (scores[id] ?: 0.0) + (1.0 / (k + idx)) + bonus
    }
    ftsIds.forEachIndexed { idx, id ->
        scores[id] = (scores[id] ?: 0.0) + (0.9 / (k + idx))
    }
    semanticIds.forEachIndexed { idx, id ->
        scores[id] = (scores[id] ?: 0.0) + (0.65 / (k + idx))
    }
    return scores.entries
        .sortedByDescending { it.value }
        .map { it.key }
}
