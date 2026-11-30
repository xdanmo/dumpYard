package com.example.dumpyard.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiKeyTesterTest {

    @Test
    fun `blank key, malformed header chars, and blank model fail before network call`() = runBlocking {
        val tester = GeminiKeyTester()

        val blankKey = tester.testKey("   ", "gemini-3.5-flash-lite")
        assertTrue(blankKey is KeyTestResult.InvalidKey)

        val multilinePaste = tester.testKey("---\nname: unslop ✨\n---", "gemini-3.5-flash-lite")
        assertTrue(multilinePaste is KeyTestResult.InvalidKey)

        val spacesInKey = tester.testKey("AIza key with spaces", "gemini-3.5-flash-lite")
        assertTrue(spacesInKey is KeyTestResult.InvalidKey)

        val blankModel = tester.testKey("AIzaSyFakeKey1234", "  ")
        assertTrue(blankModel is KeyTestResult.ModelUnavailable)
    }

    @Test
    fun `503 high demand falls back to models list to confirm key validity`() = runBlocking {
        val validKeyTester = GeminiKeyTester { url, _, _, _ ->
            if (url.contains(":generateContent")) {
                HttpOutcome(503, """{"error":{"message":"This model is currently experiencing high demand."}}""")
            } else {
                HttpOutcome(200, """{"models":[]}""")
            }
        }
        val validResult = validKeyTester.testKey("AIzaSyValidKey1234", "gemini-flash-latest")
        assertTrue(validResult is KeyTestResult.Valid)
        assertNotNull((validResult as KeyTestResult.Valid).warning)

        val badKeyTester = GeminiKeyTester { url, _, _, _ ->
            if (url.contains(":generateContent")) {
                HttpOutcome(503, """{"error":{"message":"This model is currently experiencing high demand."}}""")
            } else {
                HttpOutcome(400, """{"error":{"message":"API key not valid."}}""")
            }
        }
        val badResult = badKeyTester.testKey("AIzaSyInvalidKey1234", "gemini-flash-latest")
        assertTrue(badResult is KeyTestResult.InvalidKey)
    }

    @Test
    fun `classifyGeminiResponse maps status codes and scrubs echoed key`() {
        val secret = "AIzaSySecretKey9999"

        assertEquals(
            KeyTestResult.Valid("gemini-3.5-flash-lite"),
            classifyGeminiResponse(200, """{"candidates":[]}""", "gemini-3.5-flash-lite", secret),
        )

        val invalid = classifyGeminiResponse(
            400,
            """{"error":{"message":"API key not valid: $secret"}}""",
            "gemini-3.5-flash-lite",
            secret,
        )
        assertTrue(invalid is KeyTestResult.InvalidKey)
        assertFalse((invalid as KeyTestResult.InvalidKey).detail.contains(secret))
        assertTrue(invalid.detail.contains("[REDACTED]"))

        val forbidden = classifyGeminiResponse(403, "{}", "gemini-3.5-flash-lite", secret)
        assertTrue(forbidden is KeyTestResult.InvalidKey)

        val missingModel = classifyGeminiResponse(404, "{}", "bad-model", secret)
        assertTrue(missingModel is KeyTestResult.ModelUnavailable)

        val quota = classifyGeminiResponse(
            429,
            """{"error":{"message":"Resource has been exhausted (quota)"}}""",
            "gemini-3.5-flash-lite",
            secret,
        )
        assertTrue(quota is KeyTestResult.QuotaExceeded)

        val server = classifyGeminiResponse(503, "{}", "gemini-3.5-flash-lite", secret)
        assertTrue(server is KeyTestResult.ServiceError)
    }
}
