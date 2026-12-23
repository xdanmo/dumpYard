package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.ai.ChatClientResult
import io.github.xdanmo.dumpyard.ai.ChatFailureReason
import io.github.xdanmo.dumpyard.ai.ChatHistoryMessage
import io.github.xdanmo.dumpyard.ai.LibraryChatClient
import io.github.xdanmo.dumpyard.ai.TextEmbedder
import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.library.answerFromLibrary
import io.github.xdanmo.dumpyard.library.extractContentQuery
import io.github.xdanmo.dumpyard.queue.NetworkStatusProvider
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.settings.AppPreferences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext

data class AskAnswerResult(
    val answer: String,
    val citedClips: List<SavedClip>,
    val suggestions: List<String>,
    val usedGemini: Boolean,
    val fallbackReason: ChatFailureReason? = null,
)

/** Hybrid search & grounded RAG coordinator reading vectors from EmbeddingIndex and streaming Ask AI replies. */
class LibrarySearchEngine(
    private val repository: ClipRepository,
    private val embedder: TextEmbedder,
    private val chatClient: LibraryChatClient,
    private val preferences: AppPreferences,
    private val networkStatus: NetworkStatusProvider,
    private val embeddingIndex: EmbeddingIndex? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    clockMs: () -> Long = System::currentTimeMillis,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val queryEmbedCache = QueryEmbedCache(clockMs = clockMs)

    fun searchFlow(
        clips: List<SavedClip>,
        rawQuery: String,
        limit: Int = DEFAULT_SEARCH_LIMIT,
        keywordQuery: String = rawQuery,
        ftsMatchAny: Boolean = false,
    ): Flow<SearchState> = flow {
        val query = rawQuery.trim()
        val cleanKeywordQuery = keywordQuery.trim().ifEmpty { query }
        if (query.isEmpty()) {
            emit(SearchState.Idle)
            return@flow
        }
        val searchable = clips.filterNot { it.isAnalyzing }
        val byId = searchable.associateBy { it.id }

        val keywordScored = scoreAndFilterKeywordMatches(searchable, cleanKeywordQuery)
        val exactIds = keywordScored.map { it.match.clip.id }
        val strongExactIds = keywordScored
            .filter { it.match.matchedInTitle || it.match.subline.startsWith("Mentioned:") }
            .map { it.match.clip.id }
            .toSet()

        val rawFtsIds = repository.searchFtsIds(cleanKeywordQuery, matchAny = ftsMatchAny)
        val ftsCandidateClips = rawFtsIds.mapNotNull { byId[it] }
        val rankedFtsIds = scoreAndFilterKeywordMatches(ftsCandidateClips, cleanKeywordQuery)
            .map { it.match.clip.id }
            .ifEmpty { rawFtsIds }

        val rawEmbeddings = currentEmbeddingMap()
        val embeddings = if (rawEmbeddings.isEmpty()) rawEmbeddings else rawEmbeddings.filterKeys { it in byId }
        val canTrySemantic = query.length >= SearchThresholds.MIN_SEMANTIC_QUERY_CHARS &&
            embeddings.isNotEmpty() &&
            (queryEmbedCache.get(query) != null || (networkStatus.isOnline() && !queryEmbedCache.isCircuitOpen()))

        val localFusedIds = fuseHybridRanks(
            exactIds = exactIds,
            ftsIds = rankedFtsIds,
            semanticIds = emptyList(),
            strongExactIds = strongExactIds,
        ).take(limit)

        emit(SearchState.Results(query = query, orderedIds = localFusedIds, isRefining = canTrySemantic))
        if (!canTrySemantic) return@flow

        val queryVec = resolveQueryVector(query)
        if (queryVec == null) {
            emit(SearchState.Results(query = query, orderedIds = localFusedIds, isRefining = false))
            return@flow
        }

        val semanticRankedIds = scoreSemanticMatches(queryVec, embeddings)
        val fullFusedIds = fuseHybridRanks(
            exactIds = exactIds,
            ftsIds = rankedFtsIds,
            semanticIds = semanticRankedIds,
            strongExactIds = strongExactIds,
        ).take(limit)
        emit(SearchState.Results(query = query, orderedIds = fullFusedIds, isRefining = false))
    }.flowOn(computeDispatcher)

    suspend fun hybridSearch(
        clips: List<SavedClip>,
        rawQuery: String,
        limit: Int = DEFAULT_SEARCH_LIMIT,
        keywordQuery: String = rawQuery,
        ftsMatchAny: Boolean = false,
    ): List<SavedClip> {
        val query = rawQuery.trim()
        val searchable = clips.filterNot { it.isAnalyzing }
        if (query.isEmpty()) return searchable.take(limit)

        val state = searchFlow(searchable, query, limit, keywordQuery, ftsMatchAny).last()
        val orderedIds = (state as? SearchState.Results)?.orderedIds.orEmpty()
        val byId = searchable.associateBy { it.id }
        return orderedIds.mapNotNull { byId[it] }
    }

    suspend fun askQuestion(
        clips: List<SavedClip>,
        question: String,
        historyTurns: List<ChatHistoryMessage> = emptyList(),
        contextClips: List<SavedClip> = emptyList(),
        onStreamDelta: (suspend (String) -> Unit)? = null,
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

        val maxRagClips = preferences.askContextLimit.value
        val contentQuery = extractContentQuery(cleanQuestion)
        val freshHits = if (contentQuery.isEmpty()) {
            // Broad overview prompts ("summarize what I saved") fall back to recent completed clips.
            clips.filter {
                !it.isAnalyzing &&
                    it.intakeStatus != ClipIntakeStatus.FAILED &&
                    it.intakeStatus != ClipIntakeStatus.WAITING_QUOTA
            }.take(maxRagClips)
        } else {
            hybridSearch(
                clips = clips,
                rawQuery = cleanQuestion,
                limit = maxRagClips,
                keywordQuery = contentQuery,
                ftsMatchAny = true,
            )
        }
        val missingContext = contextClips.filter { ctx -> !ctx.isAnalyzing && freshHits.none { it.id == ctx.id } }
        val freshLimit = if (missingContext.isEmpty()) {
            maxRagClips
        } else {
            (maxRagClips - missingContext.size.coerceAtMost((maxRagClips / 2).coerceAtLeast(1))).coerceAtLeast(1)
        }
        val retrieved = (freshHits.take(freshLimit) + missingContext).take(maxRagClips)

        val selectedModel = preferences.modelName.value
        val apiKey = withContext(ioDispatcher) { preferences.readKeyForRequest() }
        val failureReason: ChatFailureReason? = when {
            retrieved.isEmpty() -> null
            !networkStatus.isOnline() -> ChatFailureReason.NETWORK
            apiKey.isNullOrBlank() -> ChatFailureReason.AUTH
            else -> {
                var res = chatClient.answerQuestion(
                    question = cleanQuestion,
                    retrievedClips = retrieved,
                    historyTurns = historyTurns,
                    apiKey = apiKey,
                    model = selectedModel,
                    onDelta = onStreamDelta,
                )
                if (res is ChatClientResult.Failure &&
                    (res.reason == ChatFailureReason.QUOTA || res.reason == ChatFailureReason.SERVER) &&
                    !selectedModel.equals(AppPreferences.DEFAULT_MODEL, ignoreCase = true)
                ) {
                    AppDiagnostics.log(
                        "AskFallback",
                        "Model $selectedModel hit ${res.reason.name}; retrying with ${AppPreferences.DEFAULT_MODEL}",
                    )
                    res = chatClient.answerQuestion(
                        question = cleanQuestion,
                        retrievedClips = retrieved,
                        historyTurns = historyTurns,
                        apiKey = apiKey,
                        model = AppPreferences.DEFAULT_MODEL,
                        onDelta = onStreamDelta,
                    )
                }
                when (res) {
                    is ChatClientResult.Success -> {
                        val cited = res.reply.citedClipIds
                            .mapNotNull { id -> retrieved.firstOrNull { it.id == id } }
                        return AskAnswerResult(
                            answer = res.reply.answer,
                            citedClips = cited,
                            suggestions = res.reply.followUpSuggestions,
                            usedGemini = true,
                            fallbackReason = null,
                        )
                    }
                    is ChatClientResult.Failure -> res.reason
                }
            }
        }

        if (failureReason != null) {
            AppDiagnostics.log("AskFallback", "Using local library fallback: ${failureReason.name}")
        }
        return localAskAnswer(clips, cleanQuestion, contextClips, failureReason)
    }

    private suspend fun currentEmbeddingMap(): Map<String, FloatArray> {
        val indexed = embeddingIndex?.vectors?.value
        if (indexed != null && indexed.isNotEmpty()) return indexed
        if (embeddingIndex != null) {
            val fromDb = repository.listAllEmbeddings()
            if (fromDb.isNotEmpty()) return fromDb
        }
        return if (embeddingIndex == null) repository.listAllEmbeddings() else emptyMap()
    }

    private suspend fun resolveQueryVector(query: String): FloatArray? {
        queryEmbedCache.get(query)?.let { return it }
        if (!networkStatus.isOnline() || queryEmbedCache.isCircuitOpen()) return null
        val apiKey = withContext(ioDispatcher) { preferences.readKeyForRequest() } ?: return null
        val vector = embedder.embed(query, apiKey, isQuery = true)
        if (vector != null) {
            queryEmbedCache.put(query, vector)
        } else {
            queryEmbedCache.recordFailure()
        }
        return vector
    }

    companion object {
        private const val DEFAULT_SEARCH_LIMIT = 20
    }
}

internal fun localAskAnswer(
    clips: List<SavedClip>,
    question: String,
    contextClips: List<SavedClip> = emptyList(),
    fallbackReason: ChatFailureReason? = null,
): AskAnswerResult {
    val clean = question.trim()
    val (localReply, localSource) = answerFromLibrary(clips, clean, contextClips)
    val chips = if (localSource != null && !localSource.sourceUrl.isNullOrBlank() &&
        !clean.contains("link", ignoreCase = true)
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
        fallbackReason = fallbackReason,
    )
}
