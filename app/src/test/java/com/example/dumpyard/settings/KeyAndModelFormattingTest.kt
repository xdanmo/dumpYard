package com.example.dumpyard.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyAndModelFormattingTest {

    @Test
    fun `maskKeyTail exposes at most the last four characters`() {
        assertEquals("••••••••••••9fK2", maskKeyTail("  AIzaSyDemoKeyValue9fK2  "))
        assertEquals("••••", maskKeyTail("abcd"))
        assertEquals("••••", maskKeyTail("ab"))
    }

    @Test
    fun `sanitizeModelName trims prefix and falls back to default when blank`() {
        assertEquals("gemini-3.8-flash", sanitizeModelName("  models/gemini-3.8-flash "))
        assertEquals(AppPreferences.DEFAULT_MODEL, sanitizeModelName("   "))
        assertEquals(AppPreferences.DEFAULT_MODEL, sanitizeModelName(null))
    }
}
