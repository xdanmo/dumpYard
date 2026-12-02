package io.github.xdanmo.dumpyard.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xdanmo.dumpyard.ai.ChatHistoryMessage
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.IntakeEnqueueResult
import io.github.xdanmo.dumpyard.search.AskAnswerResult
import io.github.xdanmo.dumpyard.search.EmbeddingIndex
import io.github.xdanmo.dumpyard.search.LibrarySearchEngine
import io.github.xdanmo.dumpyard.search.SearchState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Reactive Room-backed library ViewModel handling intake, edits, flow-based hybrid search, Ask AI, and retries. */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val repository: ClipRepository,
    private val intakeManager: ClipIntakeManager,
    private val searchEngine: LibrarySearchEngine? = null,
    private val embeddingIndex: EmbeddingIndex? = null,
    private val searchDebounceMs: Long = 250L,
) : ViewModel() {
    val clips: StateFlow<List<SavedClip>> = repository.clipsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val similarClipEvents: SharedFlow<Pair<String, String>> = intakeManager.similarClipEvents

    private val queryFlow = MutableStateFlow("")

    val searchState: StateFlow<SearchState> = queryFlow
        .debounce { q -> if (q.isEmpty()) 0L else searchDebounceMs }
        .distinctUntilChanged()
        .combine(clips) { q, c -> q to c }
        .flatMapLatest { (q, c) ->
            if (q.isEmpty()) {
                flowOf(SearchState.Idle)
            } else {
                searchEngine?.searchFlow(c, q)
                    ?: flowOf(SearchState.Results(q, searchClips(c, q).map { it.clip.id }))
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchState.Idle)

    val hasRagEngine: Boolean
        get() = searchEngine != null

    suspend fun addClipLink(rawUrl: String): IntakeEnqueueResult = intakeManager.intakeLink(rawUrl)

    fun updateHybridSearch(query: String) {
        queryFlow.value = query.trim()
    }

    fun findSimilarClips(clipId: String): List<SavedClip> {
        val index = embeddingIndex ?: return emptyList()
        val ids = index.findSimilar(clipId, limit = 3)
        if (ids.isEmpty()) return emptyList()
        val byId = clips.value.associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    suspend fun askLibrary(
        question: String,
        historyTurns: List<ChatHistoryMessage> = emptyList(),
        contextClip: SavedClip? = null,
        onStreamDelta: (suspend (String) -> Unit)? = null,
    ): AskAnswerResult {
        val engine = searchEngine
        return if (engine != null) {
            engine.askQuestion(clips.value, question, historyTurns, contextClip, onStreamDelta)
        } else {
            val (reply, source) = answerFromLibrary(clips.value, question, contextClip)
            val chips = if (source != null && !source.sourceUrl.isNullOrBlank() &&
                !question.contains("link", ignoreCase = true)
            ) {
                listOf("Show the link")
            } else {
                emptyList()
            }
            AskAnswerResult(reply, listOfNotNull(source), chips, usedGemini = false)
        }
    }

    fun retryClip(clipId: String) {
        viewModelScope.launch { intakeManager.retryClip(clipId) }
    }

    fun reanalyzeClip(clipId: String) {
        viewModelScope.launch { intakeManager.reanalyzeClip(clipId) }
    }

    fun retryAllFailed() {
        viewModelScope.launch { intakeManager.retryAllFailed() }
    }

    fun saveClipEdits(clipId: String, draft: ClipEditDraft) {
        viewModelScope.launch {
            val updated = repository.updateClipDetails(clipId, draft)
            if (updated != null) {
                intakeManager.reembedClip(clipId)
            }
        }
    }

    private var lastRemovedEntity: ClipEntity? = null

    fun removeClip(clip: SavedClip) {
        viewModelScope.launch {
            lastRemovedEntity = repository.removeClip(clip)
        }
    }

    fun restoreLastRemoved() {
        val removed = lastRemovedEntity ?: return
        lastRemovedEntity = null
        viewModelScope.launch { repository.restoreEntity(removed) }
    }
}
