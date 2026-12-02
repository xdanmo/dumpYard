package io.github.xdanmo.dumpyard.settings

import io.github.xdanmo.dumpyard.ai.validateModelName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KeyAndModelFormattingTest {

    @Test
    fun `maskKeyTail exposes at most the last four characters`() {
        assertEquals("••••••••••••9fK2", maskKeyTail("  AIzaSyDemoKeyValue9fK2  "))
        assertEquals("••••", maskKeyTail("abcd"))
        assertEquals("••••", maskKeyTail("ab"))
    }

    @Test
    fun `sanitizeModelName trims prefix and falls back to default when blank or invalid`() {
        assertEquals("gemini-3.8-flash", sanitizeModelName("  models/gemini-3.8-flash "))
        assertEquals(AppPreferences.DEFAULT_MODEL, sanitizeModelName("   "))
        assertEquals(AppPreferences.DEFAULT_MODEL, sanitizeModelName("bad model spaces"))
        assertEquals(AppPreferences.DEFAULT_MODEL, sanitizeModelName(null))
    }

    @Test
    fun `validateModelName rejects blanks, spaces, and non-ascii`() {
        assertNull(validateModelName("gemini-3.5-flash-lite"))
        assertNull(validateModelName("models/gemini-flash-latest"))
        assertNotNull(validateModelName(" "))
        assertNotNull(validateModelName("gemini flash"))
        assertNotNull(validateModelName("gemini✨"))
    }
}
