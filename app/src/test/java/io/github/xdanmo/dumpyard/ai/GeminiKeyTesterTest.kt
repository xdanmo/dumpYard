package io.github.xdanmo.dumpyard.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class GeminiKeyTesterTest {

    @Test
    fun `blank key, malformed header chars, and invalid models fail before network call`() = runBlocking {
        var called = false
        val tester = GeminiKeyTester { _, _, _, _ ->
            called = true
            TransportResponse(200, "{}")
        }

        assertTrue(tester.testKey("   ", "gemini-3.5-flash-lite") is KeyTestResult.InvalidKey)
        assertTrue(tester.testKey("---\nname: unslop ✨\n---", "gemini-3.5-flash-lite") is KeyTestResult.InvalidKey)
        assertTrue(tester.testKey("AIza key with spaces", "gemini-3.5-flash-lite") is KeyTestResult.InvalidKey)
        assertTrue(tester.testKey("AIzaSyFakeKey1234", "  ") is KeyTestResult.ModelUnavailable)
        assertTrue(tester.testKey("AIzaSyFakeKey1234", "bad model spaces") is KeyTestResult.ModelUnavailable)
        assertFalse(called)
    }

    @Test
    fun `network exceptions map to NoInternet or secret-scrubbed ServiceError`() = runBlocking {
        val secret = "AIzaSySecretTimeoutKey99"
        val unknownHost = GeminiKeyTester { _, _, _, _ -> throw UnknownHostException("offline") }
        assertEquals(KeyTestResult.NoInternet, unknownHost.testKey(secret, "gemini-3.5-flash-lite"))

        val timeout = GeminiKeyTester { _, _, _, _ -> throw SocketTimeoutException("timed out") }
        assertEquals(KeyTestResult.NoInternet, timeout.testKey(secret, "gemini-3.5-flash-lite"))

        val refused = GeminiKeyTester { _, _, _, _ -> throw ConnectException("refused") }
        assertEquals(KeyTestResult.NoInternet, refused.testKey(secret, "gemini-3.5-flash-lite"))

        val io = GeminiKeyTester { _, _, _, _ -> throw IOException("tls failure for $secret") }
        val ioRes = io.testKey(secret, "gemini-3.5-flash-lite") as KeyTestResult.ServiceError
        assertFalse(ioRes.detail.contains(secret))
        assertTrue(ioRes.detail.contains("[REDACTED]"))
    }

    @Test
    fun `503 high demand falls back to models list to confirm key validity`() = runBlocking {
        val validKeyTester = GeminiKeyTester { url, _, _, _ ->
            if (url.contains(":generateContent")) {
                TransportResponse(503, """{"error":{"message":"This model is currently experiencing high demand."}}""")
            } else {
                TransportResponse(200, """{"models":[]}""")
            }
        }
        val validResult = validKeyTester.testKey("AIzaSyValidKey1234", "gemini-flash-latest")
        assertTrue(validResult is KeyTestResult.Valid)
        assertNotNull((validResult as KeyTestResult.Valid).warning)

        val badKeyTester = GeminiKeyTester { url, _, _, _ ->
            if (url.contains(":generateContent")) {
                TransportResponse(503, """{"error":{"message":"This model is currently experiencing high demand."}}""")
            } else {
                TransportResponse(400, """{"error":{"message":"API key not valid."}}""")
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

        assertTrue(classifyGeminiResponse(401, "{}", "gemini-3.5-flash-lite", secret) is KeyTestResult.InvalidKey)
        assertTrue(classifyGeminiResponse(403, "{}", "gemini-3.5-flash-lite", secret) is KeyTestResult.InvalidKey)
        assertTrue(classifyGeminiResponse(404, "{}", "bad-model", secret) is KeyTestResult.ModelUnavailable)

        val quota = classifyGeminiResponse(
            429,
            """{"error":{"message":"Resource has been exhausted (quota)"}}""",
            "gemini-3.5-flash-lite",
            secret,
        )
        assertTrue(quota is KeyTestResult.QuotaExceeded)
        assertFalse((quota as KeyTestResult.QuotaExceeded).detail.contains("Try switching"))

        val otherModelQuota = classifyGeminiResponse(
            429,
            """{"error":{"message":"Resource has been exhausted (quota)"}}""",
            "gemini-3.8-flash",
            secret,
        )
        assertTrue(otherModelQuota is KeyTestResult.QuotaExceeded)
        assertTrue((otherModelQuota as KeyTestResult.QuotaExceeded).detail.contains("gemini-3.5-flash-lite"))

        val server = classifyGeminiResponse(500, "{}", "gemini-3.5-flash-lite", secret)
        assertTrue(server is KeyTestResult.ServiceError)
    }
}
