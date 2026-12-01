package com.example.dumpyard.library

enum class LibraryCategory(val label: String) {
    AiTools("AI tools"),
    Recipes("Recipes"),
    Ideas("Ideas"),
    Places("Places"),
}

enum class ClipKind(val label: String) {
    Reel("Reel"),
    Short("Short"),
}

data class SavedClip(
    val id: String,
    val title: String,
    val snippet: String?,
    val category: LibraryCategory?,
    val kind: ClipKind,
    val timeLabel: String,
    val isAnalyzing: Boolean = false,
    val isSample: Boolean = true,
    val sourceUrl: String? = null,
    val linkHint: String? = null,
    val tools: List<String> = emptyList(),
    val actionItems: List<String> = emptyList(),
    val alternatives: List<String> = emptyList(),
)

sealed interface ClipLinkStatus {
    data object Empty : ClipLinkStatus
    data class Ready(val platform: String, val kind: ClipKind, val normalizedUrl: String) : ClipLinkStatus
    data class Unsupported(val reason: String) : ClipLinkStatus
}

data class SearchMatch(
    val clip: SavedClip,
    val matchedInTitle: Boolean,
    val subline: String,
)

/** Validates a pasted Instagram Reel or public YouTube Short URL with strict host matching. */
fun parseClipLink(rawUrl: String): ClipLinkStatus {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return ClipLinkStatus.Empty
    if (trimmed.any { it.isWhitespace() }) {
        return ClipLinkStatus.Unsupported("Links cannot contain spaces or line breaks")
    }

    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }
    val lower = withScheme.lowercase()

    return when {
        Regex("""^https?://(www\.|m\.)?instagram\.com/(reel|reels)/[a-z0-9_-]+/?([?#].*)?$""").matches(lower) -> {
            ClipLinkStatus.Ready(
                platform = "Instagram Reel",
                kind = ClipKind.Reel,
                normalizedUrl = trimmed,
            )
        }
        Regex("""^https?://(www\.|m\.)?(youtube\.com/shorts/|youtu\.be/)[a-z0-9_-]+/?([?#].*)?$""").matches(lower) -> {
            ClipLinkStatus.Ready(
                platform = "YouTube Short",
                kind = ClipKind.Short,
                normalizedUrl = trimmed,
            )
        }
        else -> ClipLinkStatus.Unsupported("Only public Instagram Reels or YouTube Shorts work")
    }
}

fun ClipLinkStatus.statusText(): String = when (this) {
    ClipLinkStatus.Empty -> "Paste a Reel or Short URL to check format"
    is ClipLinkStatus.Ready -> "$platform · Public link ready"
    is ClipLinkStatus.Unsupported -> reason
}

/** Filters clips across title, summary, and extracted tools/actions for Search. */
fun searchClips(clips: List<SavedClip>, query: String): List<SearchMatch> {
    val q = query.trim()
    val searchable = clips.filterNot { it.isAnalyzing }
    if (q.isEmpty()) {
        return searchable.map { clip ->
            SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = clip.category?.label ?: clip.kind.label,
            )
        }
    }
    return searchable.mapNotNull { clip ->
        val inTitle = clip.title.contains(q, ignoreCase = true)
        val snippet = clip.snippet.orEmpty()
        val inSnippet = snippet.contains(q, ignoreCase = true)
        val inTools = clip.tools.any { it.contains(q, ignoreCase = true) }
        when {
            inTitle -> SearchMatch(clip = clip, matchedInTitle = true, subline = "Title match")
            inSnippet -> SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = "Summary: ${extractMatchSnippet(snippet, q)}",
            )
            inTools -> SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = "Tool: ${clip.tools.first { it.contains(q, ignoreCase = true) }}",
            )
            else -> null
        }
    }
}

private fun extractMatchSnippet(text: String, query: String): String {
    val idx = text.indexOf(query, ignoreCase = true)
    if (idx < 0) return text
    val start = (idx - 12).coerceAtLeast(0).let { s ->
        if (s == 0) 0 else text.indexOf(' ', s).takeIf { it in s..idx }?.plus(1) ?: s
    }
    val rawEnd = (idx + query.length + 18).coerceAtMost(text.length)
    val end = if (rawEnd == text.length) rawEnd else {
        text.lastIndexOf(' ', rawEnd).takeIf { it >= idx + query.length } ?: rawEnd
    }
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    return prefix + text.substring(start, end).trim() + suffix
}

private val STOP_WORDS = setOf(
    "the", "and", "for", "that", "this", "with", "what", "was", "show",
    "from", "into", "about", "you", "your", "have", "are", "can", "how",
    "why", "did", "link", "links", "alternative", "alternatives", "which",
)

/** Grounded local recall helper matching only clips present in [clips], preserving [contextClip] for follow-ups. */
fun answerFromLibrary(
    clips: List<SavedClip>,
    question: String,
    contextClip: SavedClip? = null,
): Pair<String, SavedClip?> {
    val q = question.trim().lowercase()
    val terms = q.split(Regex("""\W+""")).filter { it.length >= 3 && it !in STOP_WORDS }
    val searchable = clips.filterNot { it.isAnalyzing }
    val matched = if (terms.isEmpty()) {
        null
    } else {
        searchable
            .maxByOrNull { clip ->
                val haystack = clipSearchText(clip)
                terms.count { haystack.contains(it) }
            }
            ?.takeIf { clip ->
                val haystack = clipSearchText(clip)
                terms.any { haystack.contains(it) }
            }
    }

    val isLinkFollowUp = q.contains("link")
    val isAlternativesFollowUp = q.contains("alternative")
    val best = when {
        matched != null -> matched
        (isLinkFollowUp || isAlternativesFollowUp) && contextClip != null -> contextClip
        else -> null
    }

    return when {
        best == null -> "No saved clip matched \"$question\". Answers search only what is saved on this phone." to null
        isLinkFollowUp -> (
            best.linkHint ?: best.sourceUrl ?: "No extracted caption link is stored for \"${best.title}\" yet."
            ) to best
        isAlternativesFollowUp -> (
            if (best.alternatives.isNotEmpty()) {
                "Alternatives noted in this clip: ${best.alternatives.joinToString(", ")}."
            } else {
                "No alternatives listed yet in the note for \"${best.title}\"."
            }
            ) to best
        else -> {
            val details = buildList {
                best.snippet?.let { add(it) }
                if (best.tools.isNotEmpty()) add("Tools: ${best.tools.joinToString(", ")}.")
                if (best.actionItems.isNotEmpty()) add("Action: ${best.actionItems.first()}")
            }
            (details.joinToString(" ").ifEmpty { "Closest saved ${best.kind.label.lowercase()}: ${best.title}." }) to best
        }
    }
}

private fun clipSearchText(clip: SavedClip): String = buildString {
    append(clip.title).append(' ')
    append(clip.snippet.orEmpty()).append(' ')
    append(clip.category?.label.orEmpty()).append(' ')
    append(clip.tools.joinToString(" ")).append(' ')
    append(clip.actionItems.joinToString(" ")).append(' ')
    append(clip.alternatives.joinToString(" "))
}.lowercase()

val PREVIEW_LIBRARY_CLIPS = listOf(
    SavedClip(
        id = "analyzing-demo",
        title = "Queued sample analysis",
        snippet = "Sample pending clip showing how live downloads appear while reading with Gemini.",
        category = null,
        kind = ClipKind.Reel,
        timeLabel = "Just now",
        isAnalyzing = true,
    ),
    SavedClip(
        id = "bg-remover",
        title = "Free background remover for photos",
        snippet = "Removes a photo background in one click, with two alternatives for batch product edits.",
        category = LibraryCategory.AiTools,
        kind = ClipKind.Reel,
        timeLabel = "Reel · today",
        tools = listOf("remove.bg", "PhotoRoom web cutout"),
        actionItems = listOf("Test on one product photo before batch exporting."),
        linkHint = "Caption link points to the single-photo cutout tool; batch export requires the desktop alternative.",
        alternatives = listOf("PhotoRoom web cutout", "Adobe Express quick cutout"),
    ),
    SavedClip(
        id = "morning-habits",
        title = "Five habits for a focused morning",
        snippet = "Delay caffeine 60 minutes and finish the hardest 25-minute block before messaging.",
        category = LibraryCategory.Ideas,
        kind = ClipKind.Short,
        timeLabel = "Short · yesterday",
        actionItems = listOf("Keep phone outside bedroom overnight", "Schedule one 25-minute focus sprint first"),
    ),
    SavedClip(
        id = "meal-plan",
        title = "Plan a week of meals in ten minutes",
        snippet = "Two modular grain bases paired with three roasted proteins to mix weekday dinners.",
        category = LibraryCategory.Recipes,
        kind = ClipKind.Reel,
        timeLabel = "Reel · Nov 29",
        actionItems = listOf("Prep two roasted sheet pans on Sunday evening."),
    ),
    SavedClip(
        id = "cold-email",
        title = "Three cold email tools worth trying",
        snippet = "Compares seat pricing, domain warm-up limits, and CSV bounce checks.",
        category = LibraryCategory.AiTools,
        kind = ClipKind.Reel,
        timeLabel = "Reel · Nov 29",
        tools = listOf("Instantly", "Smartlead", "Apollo"),
    ),
    SavedClip(
        id = "cafes-hyd",
        title = "Quiet cafes with good wifi in Hyderabad",
        snippet = "Power outlets along the back wall, low music before 5 PM, reliable fiber backup.",
        category = LibraryCategory.Places,
        kind = ClipKind.Reel,
        timeLabel = "Reel · Nov 28",
    ),
    SavedClip(
        id = "product-photo",
        title = "Product photo tips for small shops",
        snippet = "Window side lighting setup plus clean background removal for shop catalogs.",
        category = LibraryCategory.Ideas,
        kind = ClipKind.Reel,
        timeLabel = "Reel · Nov 27",
    ),
)
