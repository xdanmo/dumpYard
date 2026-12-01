package com.example.dumpyard.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dumpyard.data.ClipRepository
import com.example.dumpyard.queue.ClipIntakeManager
import com.example.dumpyard.queue.IntakeEnqueueResult
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Reactive Room-backed library store preserving saved links, metadata, and intake retries. */
class LibraryViewModel(
    private val repository: ClipRepository,
    private val intakeManager: ClipIntakeManager,
) : ViewModel() {
    val clips: StateFlow<List<SavedClip>> = repository.clipsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    suspend fun addClipLink(rawUrl: String): IntakeEnqueueResult = intakeManager.intakeLink(rawUrl)

    fun retryClip(clipId: String) {
        viewModelScope.launch {
            intakeManager.retryClip(clipId)
        }
    }

    fun removeClip(clip: SavedClip) {
        viewModelScope.launch {
            repository.removeClip(clip)
        }
    }

    fun restoreClip(clip: SavedClip) {
        viewModelScope.launch {
            repository.restoreClip(clip)
        }
    }
}
