package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.ai.cosineSimilarity
import io.github.xdanmo.dumpyard.ai.parseEmbeddingValues
import io.github.xdanmo.dumpyard.data.decodeEmbedding
import io.github.xdanmo.dumpyard.data.encodeEmbedding
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchEngineTest {
    @Test
    fun `rank fusion keeps strong exact title and tool match ahead of fuzzy semantic hit`() {
        val ranked = fuseHybridRanks(
            exactIds = listOf("exact-app"),
            ftsIds = listOf("exact-app"),
            semanticIds = listOf("fuzzy-concept", "exact-app"),
            strongExactIds = setOf("exact-app"),
        )
        assertEquals("exact-app", ranked.first())
        assertTrue("fuzzy-concept" in ranked)
    }

    @Test
    fun `embedding round-trip Base64 and cosine similarity stay accurate`() {
        val v1 = floatArrayOf(0.8f, 0.6f, 0f)
        val decoded = decodeEmbedding(encodeEmbedding(v1))
        assertNotNull(decoded)
        assertArrayEquals(v1, decoded!!, 0.0001f)
        assertEquals(1.0f, cosineSimilarity(v1, decoded), 0.0001f)

        val parsed = parseEmbeddingValues("""{"embedding":{"values":[0.5,-0.25,0.75]}}""")
        assertNotNull(parsed)
        assertEquals(3, parsed!!.size)
    }

    @Test
    fun `diagnostics scrub API keys and session cookies`() {
        val cleaned = AppDiagnostics.scrub(
            "Failed using AIzaSyRealSecretKey99999 and sessionid=abc999xyz;",
            secret = null,
        )
        assertFalse(cleaned.contains("AIzaSyRealSecretKey99999"))
        assertFalse(cleaned.contains("abc999xyz"))
    }
}
