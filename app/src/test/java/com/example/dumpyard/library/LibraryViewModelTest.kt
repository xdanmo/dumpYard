package com.example.dumpyard.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryViewModelTest {

    @Test
    fun `addClipLink queues valid url and deduplicates repeats`() {
        val vm = LibraryViewModel()
        val initialCount = vm.clips.value.size

        assertTrue(vm.addClipLink("https://instagram.com/reel/NewReel99"))
        assertEquals(initialCount + 1, vm.clips.value.size)
        assertEquals("Queued Reel", vm.clips.value.first().title)

        // Duplicate URL and unsupported URL must be ignored
        assertFalse(vm.addClipLink("https://INSTAGRAM.COM/reel/NewReel99"))
        assertFalse(vm.addClipLink("https://example.com/nope"))
        assertEquals(initialCount + 1, vm.clips.value.size)
    }

    @Test
    fun `removeClip and restoreClip preserve original order`() {
        val vm = LibraryViewModel()
        val target = vm.clips.value[2]
        val removedAt = vm.removeClip(target)

        assertEquals(2, removedAt)
        assertFalse(vm.clips.value.contains(target))

        vm.restoreClip(target, removedAt)
        assertEquals(target, vm.clips.value[2])
    }
}
