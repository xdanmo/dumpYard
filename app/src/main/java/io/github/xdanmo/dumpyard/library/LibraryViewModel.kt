package io.github.xdanmo.dumpyard.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xdanmo.dumpyard.data.ClipEditDraft
import io.github.xdanmo.dumpyard.data.ClipEntity
import io.github.xdanmo.dumpyard.data.ClipRepository
import io.github.xdanmo.dumpyard.queue.ClipIntakeManager
import io.github.xdanmo.dumpyard.queue.IntakeEnqueueResult
import io.github.xdanmo.dumpyard.search.AskAnswerResult
import io.github.xdanmo.dumpyard.search.LibrarySearchEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Reactive Room-backed library ViewModel handling intake, edits, hybrid search, RAG Ask AI, and retries. */
class LibraryViewModel(
    private val repository: ClipRepository,
    private val intakeManager: ClipIntakeManager,
    private val searchEngine: LibrarySearchEngine? = null,
) : ViewModel() {
    val clips: StateFlow<List<SavedClip>> = repository.clipsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _hybridSearchIds = MutableStateFlow<List<String>?>(null)
    val hybridSearchIds: StateFlow<List<String>?> = _hybridSearchIds.asStateFlow()
    private var searchJob: Job? = null

    val hasRagEngine: Boolean
        get() = searchEngine != null

    suspend fun addClipLink(rawUrl: String): IntakeEnqueueResult = intakeManager.intakeLink(rawUrl)

    fun updateHybridSearch(query: String) {
        searchJob?.cancel()
        val clean = query.trim()
        if (clean.isEmpty() || searchEngine == null) {
            _hybridSearchIds.value = null
            return
        }
        searchJob = viewModelScope.launch {
            val matches = searchEngine.hybridSearch(clips.value, clean)
            _hybridSearchIds.value = matches.map { it.id }
        }
    }

    suspend fun askLibrary(
        question: String,
        historySummary: String = "",
        contextClip: SavedClip? = null,
    ): AskAnswerResult {
        val engine = searchEngine
        return if (engine != null) {
            engine.askQuestion(clips.value, question, historySummary, contextClip)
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
