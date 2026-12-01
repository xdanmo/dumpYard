package com.example.dumpyard.library

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Session library store preserving preview/queued clips across configuration changes. */
class LibraryViewModel : ViewModel() {
    private val _clips = MutableStateFlow(PREVIEW_LIBRARY_CLIPS)
    val clips: StateFlow<List<SavedClip>> = _clips.asStateFlow()

    /** Queues a valid public Reel/Short URL; returns true when newly added or false if duplicate. */
    fun addClipLink(rawUrl: String): Boolean {
        val status = parseClipLink(rawUrl)
        if (status !is ClipLinkStatus.Ready) return false
        val normalized = status.normalizedUrl
        val exists = _clips.value.any {
            it.sourceUrl.equals(normalized, ignoreCase = true)
        }
        if (exists) return false

        val newClip = SavedClip(
            id = "pending-${System.nanoTime()}",
            title = "Queued ${status.kind.label}",
            snippet = "$normalized (video download ships in Phase 2)",
            category = null,
            kind = status.kind,
            timeLabel = "Just now",
            isAnalyzing = true,
            isSample = false,
            sourceUrl = normalized,
        )
        _clips.update { listOf(newClip) + it }
        return true
    }

    fun removeClip(clip: SavedClip): Int {
        val idx = _clips.value.indexOf(clip)
        if (idx >= 0) {
            _clips.update { current -> current.filterNot { it == clip } }
        }
        return idx
    }

    fun restoreClip(clip: SavedClip, index: Int) {
        _clips.update { current ->
            if (current.contains(clip)) current
            else current.toMutableList().apply { add(index.coerceIn(0, size), clip) }
        }
    }
}
