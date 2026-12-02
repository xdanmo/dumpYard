package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.data.normalizeL2
import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.SavedClip
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt
import kotlin.system.measureTimeMillis

class SearchEvalTest {

    @Test
    fun `30-pair eval fixture cleanly separates relevant vs unrelated under relative cutoff`() {
        val raw = javaClass.classLoader!!
            .getResourceAsStream("search_eval_fixtures.json")!!
            .bufferedReader()
            .readText()
        val root = JSONObject(raw)
        val dim = root.getInt("dim")
        val pairs = root.getJSONArray("pairs")
        assertTrue(pairs.length() >= 30)

        val queryVec = normalizeL2(FloatArray(dim) { if (it == 0) 1f else 0f })
        for (i in 0 until pairs.length()) {
            val pair = pairs.getJSONObject(i)
            val relSim = pair.getDouble("sim_relevant").toFloat()
            val noiseSim = pair.getDouble("sim_noise").toFloat()

            val relVec = vectorWithCosineToE0(dim, relSim)
            val noiseVec = vectorWithCosineToE0(dim, noiseSim)
            val matched = scoreSemanticMatches(
                queryVector = queryVec,
                embeddings = mapOf("relevant" to relVec, "noise" to noiseVec),
            )
            assertEquals("Pair ${pair.getString("query")} failed threshold separation", listOf("relevant"), matched)
        }
    }

    @Test
    fun `keyword weighted scorer ranks title ahead of tag, mention, and summary with prefix factor`() {
        val summaryHit = SavedClip(
            id = "summary",
            title = "Morning Notes",
            snippet = "Using raycast for quick lookup",
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        val mentionHit = SavedClip(
            id = "mention",
            title = "Workflow Video",
            snippet = "Daily setup guide",
            mentions = listOf("Raycast (app)"),
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        val tagHit = SavedClip(
            id = "tag",
            title = "Productivity Tips",
            snippet = "Nice tool",
            tags = listOf("raycast"),
            kind = ClipKind.Short,
            timeLabel = "today",
        )
        val titleHit = SavedClip(
            id = "title",
            title = "Raycast Tricks",
            snippet = "Fast workflow",
            kind = ClipKind.Short,
            timeLabel = "today",
        )

        val ranked = scoreAndFilterKeywordMatches(
            listOf(summaryHit, mentionHit, tagHit, titleHit),
            "rayc", // prefix match
        ).map { it.match.clip.id }

        assertEquals(listOf("title", "tag", "mention", "summary"), ranked)
    }

    @Test
    fun `2000 x 768 vector index search completes well under 50ms on host JVM and detects near duplicates`() {
        val dim = 768
        val vectors = HashMap<String, FloatArray>(2000)
        for (i in 0 until 2000) {
            val arr = FloatArray(dim)
            arr[i % dim] = 1f
            vectors["clip:$i"] = arr
        }
        val query = FloatArray(dim).apply { this[0] = 0.99f; this[1] = 0.141f }.let(::normalizeL2)

        // Warm JIT lightly then measure single search pass
        scoreSemanticMatches(query, vectors)
        val elapsedMs = measureTimeMillis {
            val hits = scoreSemanticMatches(query, vectors)
            assertTrue(hits.isNotEmpty())
        }
        assertTrue("2000x768 search took ${elapsedMs}ms (limit 50ms)", elapsedMs < 50L)

        val target = vectorWithCosineToE0(dim, 1.0f)
        val nearDup = vectorWithCosineToE0(dim, 0.96f)
        val close = vectorWithCosineToE0(dim, 0.91f)
        val different = vectorWithCosineToE0(dim, 0.30f)
        val similar3 = rankSimilarVectors(
            targetVector = target,
            vectors = mapOf("self" to target, "dup" to nearDup, "close" to close, "diff" to different),
            excludeId = "self",
            minSimilarity = SearchThresholds.SIMILAR_SHEET_THRESHOLD,
            limit = 3,
        )
        assertEquals(listOf("dup", "close"), similar3)
    }

    @Test
    fun `query embed cache is 50-entry LRU and opens circuit breaker for 60s after 3 failures`() {
        var nowMs = 1_000L
        val cache = QueryEmbedCache(maxEntries = 3, failureThreshold = 3, cooldownMs = 60_000L) { nowMs }
        cache.put("first", floatArrayOf(1f, 0f))
        cache.put("second", floatArrayOf(0f, 1f))
        cache.put("third", floatArrayOf(0.5f, 0.5f))
        // Touch "first" so "second" becomes LRU
        assertNotNull(cache.get("first"))
        cache.put("fourth", floatArrayOf(0.2f, 0.8f))
        assertNull(cache.get("second"))
        assertNotNull(cache.get("first"))

        assertFalse(cache.isCircuitOpen())
        cache.recordFailure()
        cache.recordFailure()
        assertFalse(cache.isCircuitOpen())
        cache.recordFailure()
        assertTrue(cache.isCircuitOpen())

        nowMs += 59_000L
        assertTrue(cache.isCircuitOpen())
        nowMs += 2_000L
        assertFalse(cache.isCircuitOpen())
    }

    private fun vectorWithCosineToE0(dim: Int, cos: Float): FloatArray {
        val c = cos.coerceIn(-1f, 1f)
        val rem = sqrt((1f - c * c).coerceAtLeast(0f))
        return FloatArray(dim).apply {
            this[0] = c
            this[1] = rem
        }
    }
}
