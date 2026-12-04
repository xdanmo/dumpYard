package io.github.xdanmo.dumpyard.search

import io.github.xdanmo.dumpyard.ai.cosineSimilarity
import io.github.xdanmo.dumpyard.ai.parseEmbeddingValues
import io.github.xdanmo.dumpyard.data.buildIndexText
import io.github.xdanmo.dumpyard.data.toBlob
import io.github.xdanmo.dumpyard.data.toFloatArray
import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    fun `embedding blob round-trip normalizes L2 and preserves cosine similarity`() {
        val raw = floatArrayOf(3f, 4f, 0f)
        val decoded = raw.toBlob().toFloatArray()
        assertNotNull(decoded)
        assertArrayEquals(floatArrayOf(0.6f, 0.8f, 0f), decoded!!, 0.0001f)
        assertEquals(1.0f, cosineSimilarity(raw, decoded), 0.0001f)

        val parsed = parseEmbeddingValues("""{"embedding":{"values":[3.0,4.0,0.0]}}""")
        assertNotNull(parsed)
        assertArrayEquals(floatArrayOf(0.6f, 0.8f, 0f), parsed!!, 0.0001f)

        val nanBlob = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(1f).putFloat(Float.NaN).putFloat(0f).array()
        assertNull(nanBlob.toFloatArray())
        val infBlob = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(1f).putFloat(Float.POSITIVE_INFINITY).putFloat(0f).array()
        assertNull(infBlob.toFloatArray())
    }

    @Test
    fun `buildIndexText skips not-mentioned noise consistently`() {
        val doc1 = buildIndexText(
            title = "  Raycast  ",
            summary = "Launcher app",
            mentions = listOf("not mentioned", "Raycast (app)"),
            tags = listOf("tools", ""),
        )
        val doc2 = buildIndexText(
            title = "Raycast",
            summary = "Launcher app",
            mentions = listOf("Raycast (app)"),
            tags = listOf("tools"),
        )
        assertEquals(doc1, doc2)
        assertFalse(doc1.contains("not mentioned"))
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
