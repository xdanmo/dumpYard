package io.github.xdanmo.dumpyard.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDiagnosticsAndCookiesTest {

    @Test
    fun `scrub strips keys headers tokens session cookies Netscape lines and non-v query params across fixtures`() {
        val fixtures = listOf(
            "Key failed: AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz123456" to "AIzaSy",
            "x-goog-api-key: super_secret_header_value_123" to "super_secret_header_value_123",
            "Authorization: Bearer ya29.a0AfH6SMFakeBearerToken" to "ya29.a0AfH6SMFakeBearerToken",
            "Cookie: sessionid=ig_secret_123; csrftoken=csrf_999" to "ig_secret_123",
            "Set-Cookie: SAPISID=google_sapisid_secret; HttpOnly" to "google_sapisid_secret",
            "https://api.example/v1?key=AIzaFakeQuery1234567890&foo=bar" to "AIzaFakeQuery",
            "https://cdn.example/video.mp4?token=secretTok888&sig=deadbeef999" to "secretTok888",
            ".instagram.com\tTRUE\t/\tTRUE\t1893456000\tsessionid\tmy_netscape_secret" to "my_netscape_secret",
            "#HttpOnly_.instagram.com\tTRUE\t/\tTRUE\t1893456000\tdatR\tdatr_secret_val" to "datr_secret_val",
            "ds_user_id=9876543210; mid=midSecretVal; ig_did=igDidVal; rur=rurVal" to "9876543210",
            "datr=datrSec; sb=sbSec; c_user=111222; xs=xsSecretVal" to "xsSecretVal",
            "__Secure-1PSID=securePsidVal; LOGIN_INFO=loginInfoVal" to "securePsidVal",
            "SID=sidVal; HSID=hsidVal; SSID=ssidVal; APISID=apisidVal" to "apisidVal",
            "csrftoken=csrfSecretVal123; expired" to "csrfSecretVal123",
            "https://www.instagram.com/reel/C9k1/?igsh=trackingToken123&utm_source=ig" to "trackingToken123",
        )

        assertTrue(fixtures.size >= 15)
        fixtures.forEach { (raw, secretSubstr) ->
            val scrubbed = AppDiagnostics.scrub(raw)
            assertFalse("Secret leaked for input [$raw] -> [$scrubbed]", scrubbed.contains(secretSubstr))
        }

        // YouTube ?v= is retained for diagnostics while tracking params (&si=...) are removed.
        val ytUrl = AppDiagnostics.scrub("Fetched https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=tracking99")
        assertTrue(ytUrl.contains("v=dQw4w9WgXcQ"))
        assertFalse(ytUrl.contains("tracking99"))

        // logError passes through scrub without needing an explicit secret parameter.
        AppDiagnostics.clear()
        AppDiagnostics.logError(
            "TestTag",
            RuntimeException("Failed with Bearer ya29.LeakInsideException and sessionid=LeakSess99"),
        )
        val logged = AppDiagnostics.snapshot().last()
        assertFalse(logged.contains("LeakInsideException"))
        assertFalse(logged.contains("LeakSess99"))
    }

    @Test
    fun `parseAndFilterNetscapeCookies validates 7-column syntax and keeps only instagram domains`() {
        val mixedInput = """
            # Netscape HTTP Cookie File
            .google.com	TRUE	/	TRUE	1893456000	NID	should_drop_google
            .instagram.com	TRUE	/	TRUE	1893456000	sessionid	ig_keep_1
            #HttpOnly_.instagram.com	TRUE	/	TRUE	1893456000	csrftoken	ig_keep_2
        """.trimIndent()

        val parsed = parseAndFilterNetscapeCookies(mixedInput)
        assertTrue(parsed.isSuccess)
        val out = parsed.getOrThrow()
        assertTrue(out.contains("ig_keep_1"))
        assertTrue(out.contains("ig_keep_2"))
        assertFalse(out.contains("should_drop_google"))

        val nonIgOnly = parseAndFilterNetscapeCookies(".example.com\tTRUE\t/\tTRUE\t0\tfoo\tbar")
        assertTrue(nonIgOnly.isFailure)

        val junk = parseAndFilterNetscapeCookies("session_cookie=not_netscape_format")
        assertTrue(junk.isFailure)

        val blank = parseAndFilterNetscapeCookies("   \n# just comment  ")
        assertTrue(blank.isFailure)

        assertEquals("••••9fK2", maskKeyTail("AIzaSyFakeKey9fK2").replace("••••••••••••", "••••"))
    }
}
