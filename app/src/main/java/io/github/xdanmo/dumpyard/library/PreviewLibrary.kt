package io.github.xdanmo.dumpyard.library

import io.github.xdanmo.dumpyard.data.ClipIntakeStatus
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import io.github.xdanmo.dumpyard.intake.ClipPlatform
import io.github.xdanmo.dumpyard.intake.classifyClipLink
import io.github.xdanmo.dumpyard.search.scoreAndFilterKeywordMatches

enum class ClipKind(val label: String) {
    Reel("Reel"),
    Short("Short"),
    Video("Video"),
}

data class SavedClip(
    val id: String,
    val canonicalId: String = id,
    val title: String,
    val snippet: String?,
    val mentions: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val intakeStatus: ClipIntakeStatus = ClipIntakeStatus.QUEUED,
    val errorKind: DownloadErrorKind? = null,
    val errorMessage: String? = null,
    val retryActionLabel: String? = null,
    val kind: ClipKind,
    val timeLabel: String,
    val isAnalyzing: Boolean = false,
    val sourceUrl: String? = null,
    val createdAtMs: Long = 0L,
    val hasEmbedding: Boolean = false,
) {
    val canRetry: Boolean
        get() = intakeStatus == ClipIntakeStatus.QUEUED ||
            intakeStatus == ClipIntakeStatus.WAITING_QUOTA ||
            intakeStatus == ClipIntakeStatus.FAILED
}

sealed interface ClipLinkStatus {
    data object Empty : ClipLinkStatus
    data class Ready(
        val platform: ClipPlatform,
        val kind: ClipKind,
        val videoId: String,
        val canonicalId: String,
        val normalizedUrl: String,
    ) : ClipLinkStatus {
        val platformLabel: String
            get() = when {
                platform == ClipPlatform.INSTAGRAM -> "Instagram Reel"
                kind == ClipKind.Short -> "YouTube Short"
                else -> "YouTube Video"
            }
    }

    data class Unsupported(val reason: String) : ClipLinkStatus
}

data class SearchMatch(
    val clip: SavedClip,
    val matchedInTitle: Boolean,
    val subline: String,
)

/** Classifies a pasted Instagram Reel or public YouTube Short/Video URL cleanly. */
fun parseClipLink(rawUrl: String): ClipLinkStatus = classifyClipLink(rawUrl)

fun ClipLinkStatus.statusText(): String = when (this) {
    ClipLinkStatus.Empty -> "Paste an Instagram Reel, YouTube Short, or YouTube video link"
    is ClipLinkStatus.Ready -> "$platformLabel · Ready to analyze"
    is ClipLinkStatus.Unsupported -> reason
}

/** Filters and ranks clips across title, description, mentioned items, and tags using the shared scorer. */
fun searchClips(clips: List<SavedClip>, query: String): List<SearchMatch> =
    scoreAndFilterKeywordMatches(clips, query).map { it.match }

private val STOP_WORDS = setOf(
    "the", "and", "or", "for", "that", "this", "with", "what", "was", "were",
    "show", "tell", "give", "find", "list", "summarize", "explain", "describe",
    "from", "into", "about", "you", "your", "me", "my", "we", "our", "they",
    "have", "has", "had", "are", "can", "could", "would", "should", "will",
    "how", "why", "who", "when", "where", "which", "is", "in", "on", "at",
    "to", "of", "it", "its", "those", "these", "there", "here", "any", "all",
    "some", "more", "else", "please", "did", "do", "does", "link", "links",
    "video", "videos", "reel", "reels", "short", "shorts", "clip", "clips",
    "saved", "save", "library", "dumpyard", "recent", "recently", "everything",
)

private val FOLLOW_UP_TERMS = setOf(
    "this", "that", "it", "those", "these", "link", "links", "url",
    "more", "details", "summary", "tool", "tools", "app", "apps", "mention", "mentioned",
)

private val QUERY_SPLIT_REGEX = Regex("""[^\p{L}\p{N}_-]+""")

internal fun extractContentQuery(rawQuery: String): String =
    rawQuery.trim()
        .lowercase()
        .split(QUERY_SPLIT_REGEX)
        .filter { it.isNotEmpty() && it !in STOP_WORDS }
        .joinToString(" ")

/** Grounded local recall helper matching only saved title, description, mentioned items, tags, and video link. */
fun answerFromLibrary(
    clips: List<SavedClip>,
    question: String,
    contextClips: List<SavedClip> = emptyList(),
): Pair<String, SavedClip?> {
    val clean = question.trim()
    val searchable = clips.filterNot { it.isAnalyzing }
    val tokens = clean.lowercase().split(QUERY_SPLIT_REGEX).filter { it.isNotEmpty() }
    val contentTokens = tokens.filter { it !in STOP_WORDS && it !in FOLLOW_UP_TERMS }
    val contentQuery = extractContentQuery(clean)
    val matched = if (contentQuery.isEmpty()) {
        null
    } else {
        scoreAndFilterKeywordMatches(searchable, contentQuery).firstOrNull()?.match?.clip
    }

    val isLinkFollowUp = tokens.any { it == "link" || it == "links" }
    val isFollowUp = isLinkFollowUp || tokens.any { it in FOLLOW_UP_TERMS }
    val fallbackContext = contextClips.firstOrNull { !it.isAnalyzing }
    val best = matched ?: if (isFollowUp && contentTokens.isEmpty()) fallbackContext else null

    return when {
        best == null -> "No saved clip matched \"$question\". Answers search only what is saved on this phone." to null
        isLinkFollowUp -> (best.sourceUrl ?: "No video link stored for \"${best.title}\".") to best
        else -> {
            val details = buildList {
                best.snippet?.let { add(it) }
                if (best.mentions.isNotEmpty()) add("Mentioned: ${best.mentions.joinToString(", ")}.")
                if (best.tags.isNotEmpty()) add("Tags: ${best.tags.joinToString(", ")}.")
            }
            (details.joinToString(" ").ifEmpty { "Closest saved ${best.kind.label.lowercase()}: ${best.title}." }) to best
        }
    }
}
