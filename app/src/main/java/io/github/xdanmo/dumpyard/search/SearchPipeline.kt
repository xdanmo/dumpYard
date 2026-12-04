package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.ai.cosineSimilarity
import io.github.xdanmo.dumpyard.library.SavedClip
import io.github.xdanmo.dumpyard.library.SearchMatch
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

sealed interface SearchState {
    data object Idle : SearchState
    data class Results(
        val query: String,
        val orderedIds: List<String>,
        val isRefining: Boolean = false,
    ) : SearchState
}

/**
 * Semantic cutoff thresholds measured across 768-dim L2-normalized embedding pairs in SearchEvalTest
 * (`src/test/resources/search_eval_fixtures.json`): unrelated pairs scored <= 0.14 while relevant
 * paraphrases scored >= 0.42; MIN_ABS_SIMILARITY = 0.28f filters noise while RELATIVE_DROP_MARGIN = 0.12f
 * keeps close runners-up relative to the top match.
 */
internal object SearchThresholds {
    const val MIN_ABS_SIMILARITY = 0.28f
    const val RELATIVE_DROP_MARGIN = 0.12f
    const val SIMILAR_SHEET_THRESHOLD = 0.90f
    const val NEAR_DUPLICATE_NOTIFY_THRESHOLD = 0.95f
    const val MIN_SEMANTIC_QUERY_CHARS = 3
}

/** Single weighted keyword scorer shared between inline Search and FTS4 candidate re-ranking. */
internal data class ScoredClipMatch(
    val match: SearchMatch,
    val score: Double,
)

internal fun scoreAndFilterKeywordMatches(
    clips: List<SavedClip>,
    rawQuery: String,
): List<ScoredClipMatch> {
    val cleanQuery = rawQuery.trim()
    val searchable = clips.filterNot { it.isAnalyzing }
    if (cleanQuery.isEmpty()) {
        return searchable.map { clip ->
            ScoredClipMatch(
                match = SearchMatch(
                    clip = clip,
                    matchedInTitle = false,
                    subline = clip.tags.firstOrNull() ?: clip.kind.label,
                ),
                score = 0.0,
            )
        }
    }

    val lowerQuery = cleanQuery.lowercase(Locale.US)
    val terms = TOKEN_SPLIT_REGEX.split(lowerQuery).filter { it.isNotEmpty() }.distinct()
    if (terms.isEmpty()) return emptyList()
    return searchable.mapNotNull { clip -> scoreClipForQuery(clip, lowerQuery, terms) }
        .sortedByDescending { it.score }
}

internal fun scoreClipForQuery(
    clip: SavedClip,
    lowerQuery: String,
    terms: List<String>,
): ScoredClipMatch? {
    val titleLower = clip.title.lowercase(Locale.US)
    val snippetRaw = clip.snippet.orEmpty()
    val snippetLower = snippetRaw.lowercase(Locale.US)
    val tagsJoined = clip.tags.joinToString(" ").lowercase(Locale.US)
    val mentionsJoined = clip.mentions.joinToString(" ").lowercase(Locale.US)

    var score = 0.0
    var matchedTitle = false
    var matchedTag: String? = null
    var matchedMention: String? = null
    var matchedSnippet = false

    for (term in terms) {
        score += fieldTermScore(titleLower, term, weight = 3.0) { matchedTitle = true }
        score += fieldTermScore(tagsJoined, term, weight = 2.0) {
            if (matchedTag == null) matchedTag = clip.tags.firstOrNull { it.contains(term, ignoreCase = true) }
        }
        score += fieldTermScore(mentionsJoined, term, weight = 1.5) {
            if (matchedMention == null) matchedMention = clip.mentions.firstOrNull { it.contains(term, ignoreCase = true) }
        }
        score += fieldTermScore(snippetLower, term, weight = 1.0) { matchedSnippet = true }
    }

    if (score <= 0.0) return null

    // Phrase bonuses keep exact multi-word title/mention matches firmly ahead of scattered token hits.
    if (titleLower.contains(lowerQuery)) {
        score += 2.0
        matchedTitle = true
    }
    if (mentionsJoined.contains(lowerQuery)) {
        score += 1.2
    }
    if (tagsJoined.contains(lowerQuery)) {
        score += 1.2
    }

    val docChars = (clip.title.length + snippetRaw.length + tagsJoined.length + mentionsJoined.length).coerceAtLeast(40)
    val lengthNorm = sqrt(docChars / 100.0).coerceAtLeast(0.8)
    val normalizedScore = score / lengthNorm

    val subline = when {
        matchedTitle -> "Title match"
        matchedSnippet -> "Summary: ${extractSnippetForQuery(snippetRaw, lowerQuery, terms.first())}"
        matchedMention != null -> "Mentioned: $matchedMention"
        matchedTag != null -> "Tag: $matchedTag"
        else -> clip.tags.firstOrNull() ?: clip.kind.label
    }
    return ScoredClipMatch(
        match = SearchMatch(
            clip = clip,
            matchedInTitle = matchedTitle,
            subline = subline,
        ),
        score = normalizedScore,
    )
}

private inline fun fieldTermScore(
    textLower: String,
    term: String,
    weight: Double,
    onMatch: () -> Unit,
): Double {
    if (textLower.isEmpty() || term.isEmpty()) return 0.0
    val tokens = textLower.split(TOKEN_SPLIT_REGEX)
    var bestFactor = 0.0
    for (tok in tokens) {
        if (tok.isEmpty()) continue
        when {
            tok == term -> {
                bestFactor = 1.0
                break
            }
            tok.startsWith(term) -> bestFactor = max(bestFactor, 0.8)
            term.length >= 3 && tok.contains(term) -> bestFactor = max(bestFactor, 0.7)
        }
    }
    if (bestFactor > 0.0) {
        onMatch()
    }
    return weight * bestFactor
}

private val TOKEN_SPLIT_REGEX = Regex("""[^\p{L}\p{N}_-]+""")

private fun extractSnippetForQuery(text: String, fullQuery: String, fallbackTerm: String): String {
    val active = if (text.contains(fullQuery, ignoreCase = true)) fullQuery else fallbackTerm
    val idx = text.indexOf(active, ignoreCase = true)
    if (idx < 0) return text
    val start = (idx - 12).coerceAtLeast(0).let { s ->
        if (s == 0) 0 else text.indexOf(' ', s).takeIf { it in s..idx }?.plus(1) ?: s
    }
    val rawEnd = (idx + active.length + 18).coerceAtMost(text.length)
    val end = if (rawEnd == text.length) rawEnd else {
        text.lastIndexOf(' ', rawEnd).takeIf { it >= idx + active.length } ?: rawEnd
    }
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    return prefix + text.substring(start, end).trim() + suffix
}

internal fun scoreSemanticMatches(
    queryVector: FloatArray,
    embeddings: Map<String, FloatArray>,
    minAbs: Float = SearchThresholds.MIN_ABS_SIMILARITY,
    relativeMargin: Float = SearchThresholds.RELATIVE_DROP_MARGIN,
): List<String> {
    if (embeddings.isEmpty()) return emptyList()
    val scored = embeddings.entries.map { (id, vec) -> id to cosineSimilarity(queryVector, vec) }
    val topSim = scored.maxOfOrNull { it.second } ?: return emptyList()
    val cutoff = max(minAbs, topSim - relativeMargin)
    return scored.asSequence()
        .filter { (_, sim) -> sim >= cutoff }
        .sortedByDescending { (_, sim) -> sim }
        .map { (id, _) -> id }
        .toList()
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

/** Thread-safe 50-entry LRU query embedding cache + 3-failure / 60s circuit breaker. */
internal class QueryEmbedCache(
    private val maxEntries: Int = 50,
    private val failureThreshold: Int = 3,
    private val cooldownMs: Long = 60_000L,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val lru = object : LinkedHashMap<String, FloatArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>): Boolean =
            size > maxEntries
    }
    private var consecutiveFailures = 0
    private var openUntilMs = 0L

    fun get(query: String): FloatArray? = synchronized(lock) {
        lru[normalizeKey(query)]
    }

    fun put(query: String, vector: FloatArray) = synchronized(lock) {
        lru[normalizeKey(query)] = vector
        consecutiveFailures = 0
        openUntilMs = 0L
    }

    fun isCircuitOpen(): Boolean = synchronized(lock) {
        clockMs() < openUntilMs
    }

    fun recordSuccess() = synchronized(lock) {
        consecutiveFailures = 0
        openUntilMs = 0L
    }

    fun recordFailure() = synchronized(lock) {
        consecutiveFailures += 1
        if (consecutiveFailures >= failureThreshold) {
            openUntilMs = clockMs() + cooldownMs
        }
    }

    private fun normalizeKey(query: String): String = query.trim().lowercase(Locale.US)
}

private val BRACKET_CITATION_GROUP_REGEX = Regex("""\[[^\]]*#\d+[^\]]*]""")
private val BRACKET_HASH_INDEX_REGEX = Regex("""#(\d+)""")

internal fun extractBracketCitations(
    text: String,
    retrievedClips: List<SavedClip>,
): List<SavedClip> {
    val seenIds = LinkedHashSet<String>()
    val result = mutableListOf<SavedClip>()
    BRACKET_CITATION_GROUP_REGEX.findAll(text).forEach { groupMatch ->
        BRACKET_HASH_INDEX_REGEX.findAll(groupMatch.value).forEach { match ->
            val idx = match.groupValues[1].toIntOrNull()?.minus(1) ?: return@forEach
            val clip = retrievedClips.getOrNull(idx) ?: return@forEach
            if (seenIds.add(clip.id)) {
                result += clip
            }
        }
    }
    return result
}
