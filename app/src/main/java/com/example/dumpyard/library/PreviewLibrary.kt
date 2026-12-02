package com.example.dumpyard.library

import com.example.dumpyard.data.ClipIntakeStatus
import com.example.dumpyard.data.DownloadErrorKind
import com.example.dumpyard.intake.ClipPlatform
import com.example.dumpyard.intake.classifyClipLink

enum class ClipKind(val label: String) {
    Reel("Reel"),
    Short("Short"),
    Video("Video"),
}

data class SavedClip(
    val id: String,
    val canonicalId: String = "sample:$id",
    val title: String,
    val snippet: String?,
    val mentions: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val intakeStatus: ClipIntakeStatus = ClipIntakeStatus.SAMPLE,
    val errorKind: DownloadErrorKind? = null,
    val errorMessage: String? = null,
    val retryActionLabel: String? = null,
    val kind: ClipKind,
    val timeLabel: String,
    val isAnalyzing: Boolean = false,
    val isSample: Boolean = true,
    val sourceUrl: String? = null,
    val createdAtMs: Long = 0L,
    val hasEmbedding: Boolean = false,
)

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

/** Filters clips across title, description, mentioned items, and tags for inline Search. */
fun searchClips(clips: List<SavedClip>, query: String): List<SearchMatch> {
    val q = query.trim()
    val searchable = clips.filterNot { it.isAnalyzing }
    if (q.isEmpty()) {
        return searchable.map { clip ->
            SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = clip.tags.firstOrNull() ?: clip.kind.label,
            )
        }
    }
    return searchable.mapNotNull { clip ->
        val inTitle = clip.title.contains(q, ignoreCase = true)
        val snippet = clip.snippet.orEmpty()
        val inSnippet = snippet.contains(q, ignoreCase = true)
        val inMentions = clip.mentions.any { it.contains(q, ignoreCase = true) }
        val inTags = clip.tags.any { it.contains(q, ignoreCase = true) }
        when {
            inTitle -> SearchMatch(clip = clip, matchedInTitle = true, subline = "Title match")
            inSnippet -> SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = "Summary: ${extractMatchSnippet(snippet, q)}",
            )
            inMentions -> SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = "Mentioned: ${clip.mentions.first { it.contains(q, ignoreCase = true) }}",
            )
            inTags -> SearchMatch(
                clip = clip,
                matchedInTitle = false,
                subline = "Tag: ${clip.tags.first { it.contains(q, ignoreCase = true) }}",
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
    "why", "did", "link", "links", "which",
)

/** Grounded local recall helper matching only saved title, description, mentioned items, tags, and video link. */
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
    val best = when {
        matched != null -> matched
        isLinkFollowUp && contextClip != null -> contextClip
        else -> null
    }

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

private fun clipSearchText(clip: SavedClip): String = buildString {
    append(clip.title).append(' ')
    append(clip.snippet.orEmpty()).append(' ')
    append(clip.mentions.joinToString(" ")).append(' ')
    append(clip.tags.joinToString(" "))
}.lowercase()

val PREVIEW_LIBRARY_CLIPS = listOf(
    SavedClip(
        id = "analyzing-demo",
        title = "Queued sample analysis",
        snippet = "Sample pending clip showing how live saves appear while Gemini analyzes the video.",
        kind = ClipKind.Reel,
        timeLabel = "Just now",
        isAnalyzing = true,
    ),
    SavedClip(
        id = "bg-remover",
        title = "Free background remover for photos",
        snippet = "Removes a photo background in one click, with web tools for batch product edits.",
        mentions = listOf(
            "remove.bg (website) — One-click background removal for single photos",
            "PhotoRoom (app) — Batch background cutout for product images",
        ),
        tags = listOf("ai-tools", "photo", "cutout", "ecommerce"),
        kind = ClipKind.Reel,
        timeLabel = "today",
        sourceUrl = "https://www.instagram.com/reel/SampleBgCut1/",
    ),
    SavedClip(
        id = "morning-habits",
        title = "Five habits for a focused morning",
        snippet = "Delay caffeine 60 minutes and finish the hardest 25-minute block before messaging.",
        mentions = listOf("Timeboxing (technique) — Dedicated 25-minute morning focus block"),
        tags = listOf("productivity", "habits", "focus", "morning"),
        kind = ClipKind.Short,
        timeLabel = "yesterday",
        sourceUrl = "https://www.youtube.com/shorts/SampleMorning1",
    ),
    SavedClip(
        id = "meal-plan",
        title = "Plan a week of meals in ten minutes",
        snippet = "Two modular grain bases paired with three roasted proteins to mix weekday dinners.",
        mentions = listOf("Sheet-pan batch roasting (technique) — Sunday prep for modular meals"),
        tags = listOf("recipes", "meal-prep", "cooking", "dinners"),
        kind = ClipKind.Reel,
        timeLabel = "Nov 29",
        sourceUrl = "https://www.instagram.com/reel/SampleMealPrep1/",
    ),
    SavedClip(
        id = "cold-email",
        title = "Three cold email tools worth trying",
        snippet = "Compares seat pricing, domain warm-up limits, and CSV bounce checks.",
        mentions = listOf(
            "Instantly (app) — Unlimited inbox warm-up tool",
            "Smartlead (app) — Cold email sequencer and deliverability rotation",
            "Apollo (website) — Lead database and verified contact lookups",
        ),
        tags = listOf("ai-tools", "outreach", "email", "saas"),
        kind = ClipKind.Reel,
        timeLabel = "Nov 29",
        sourceUrl = "https://www.instagram.com/reel/SampleEmail1/",
    ),
    SavedClip(
        id = "cafes-hyd",
        title = "Quiet cafes with good wifi in Hyderabad",
        snippet = "Power outlets along the back wall, low music before 5 PM, reliable fiber backup.",
        mentions = listOf("Roastery Coffee House (place) — Calm outdoor/indoor work tables with outlets"),
        tags = listOf("places", "cafes", "remote-work", "hyderabad"),
        kind = ClipKind.Reel,
        timeLabel = "Nov 28",
        sourceUrl = "https://www.instagram.com/reel/SampleCafe1/",
    ),
    SavedClip(
        id = "product-photo",
        title = "Product photo tips for small shops",
        snippet = "Window side lighting setup plus clean background removal for shop catalogs.",
        mentions = listOf("Side-light bounce card (technique) — Soft shadows with natural window light"),
        tags = listOf("photography", "ecommerce", "lighting", "tips"),
        kind = ClipKind.Reel,
        timeLabel = "Nov 27",
        sourceUrl = "https://www.instagram.com/reel/SamplePhoto1/",
    ),
)
