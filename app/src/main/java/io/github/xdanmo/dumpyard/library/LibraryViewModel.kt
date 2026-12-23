package io.github.xdanmo.dumpyard.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xdanmo.dumpyard.ai.ChatFailureReason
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
import io.github.xdanmo.dumpyard.search.localAskAnswer
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import io.github.xdanmo.dumpyard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AskTurn(
    val prompt: String,
    val answer: String,
    val citedClipIds: List<String>,
    val suggestions: List<String> = emptyList(),
    val usedGemini: Boolean = false,
    val fallbackReason: ChatFailureReason? = null,
)

data class AskSessionState(
    val turns: List<AskTurn> = emptyList(),
    val isThinking: Boolean = false,
    val streamingPrompt: String? = null,
    val streamingAnswer: String = "",
)

/** Single state holder for Ask AI turns and streaming progress shared between ViewModel and standalone UI tests. */
class AskSessionController(
    private val scope: CoroutineScope,
    private val askExecutor: suspend (
        clips: List<SavedClip>,
        question: String,
        historyTurns: List<ChatHistoryMessage>,
        contextClips: List<SavedClip>,
        onStreamDelta: suspend (String) -> Unit,
    ) -> AskAnswerResult,
) {
    private val _state = MutableStateFlow(AskSessionState())
    val state: StateFlow<AskSessionState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var initialConsumed: Boolean = false

    fun reset() {
        activeJob?.cancel()
        activeJob = null
        initialConsumed = false
        _state.value = AskSessionState()
    }

    fun submitInitialIfNeeded(prompt: String?, clips: List<SavedClip>) {
        val clean = prompt?.trim().orEmpty()
        if (initialConsumed || clean.isEmpty()) return
        initialConsumed = true
        if (_state.value.turns.isEmpty() && !_state.value.isThinking) {
            submit(clean, clips)
        }
    }

    fun submit(
        question: String,
        clips: List<SavedClip>,
        pinnedClips: List<SavedClip> = emptyList(),
    ) {
        val clean = question.trim()
        val current = _state.value
        if (clean.isEmpty() || current.isThinking) return
        initialConsumed = true
        val clipsById = clips.associateBy { it.id }
        val lastCitedIds = current.turns.asReversed()
            .firstNotNullOfOrNull { t -> t.citedClipIds.takeIf { it.isNotEmpty() } }
            .orEmpty()
        val contextClips = (pinnedClips + lastCitedIds.mapNotNull { clipsById[it] }).distinctBy { it.id }
        val history = current.turns.takeLast(6).map { ChatHistoryMessage(it.prompt, it.answer) }

        _state.update {
            it.copy(
                isThinking = true,
                streamingPrompt = clean,
                streamingAnswer = "",
            )
        }
        activeJob = scope.launch {
            val res = runCatchingCancellable {
                askExecutor(clips, clean, history, contextClips) { partial ->
                    _state.update { it.copy(streamingAnswer = partial) }
                }
            }
                .onFailure { AppDiagnostics.logError("Ask", it) }
                .getOrNull()
                ?: localAskAnswer(clips, clean, contextClips)

            _state.update { latest ->
                latest.copy(
                    turns = latest.turns + AskTurn(
                        prompt = clean,
                        answer = res.answer,
                        citedClipIds = res.citedClips.map { it.id },
                        suggestions = res.suggestions,
                        usedGemini = res.usedGemini,
                        fallbackReason = res.fallbackReason,
                    ),
                    isThinking = false,
                    streamingPrompt = null,
                    streamingAnswer = "",
                )
            }
        }
    }

    fun cancelActive() {
        activeJob?.cancel()
        activeJob = null
        _state.update { current ->
            if (!current.isThinking) return@update current
            val partial = current.streamingAnswer.trim()
            val prompt = current.streamingPrompt
            val turns = if (partial.isNotEmpty() && !prompt.isNullOrBlank()) {
                current.turns + AskTurn(
                    prompt = prompt,
                    answer = "$partial\n\n(Stopped)",
                    citedClipIds = emptyList(),
                    usedGemini = true,
                )
            } else {
                current.turns
            }
            current.copy(
                turns = turns,
                isThinking = false,
                streamingPrompt = null,
                streamingAnswer = "",
            )
        }
    }
}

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
                searchEngine?.searchFlow(c, q, limit = c.size.coerceAtLeast(20))
                    ?: flowOf(SearchState.Results(q, searchClips(c, q).map { it.clip.id }))
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchState.Idle)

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

    val askSession = AskSessionController(viewModelScope) { activeClips, question, historyTurns, contextClips, onDelta ->
        askLibrary(question, historyTurns, contextClips, onDelta, activeClips)
    }

    fun startAskSession() {
        askSession.reset()
    }

    suspend fun askLibrary(
        question: String,
        historyTurns: List<ChatHistoryMessage> = emptyList(),
        contextClips: List<SavedClip> = emptyList(),
        onStreamDelta: (suspend (String) -> Unit)? = null,
        snapshotClips: List<SavedClip> = clips.value,
    ): AskAnswerResult {
        val engine = searchEngine
        return if (engine != null) {
            engine.askQuestion(snapshotClips, question, historyTurns, contextClips, onStreamDelta)
        } else {
            localAskAnswer(snapshotClips, question, contextClips)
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
