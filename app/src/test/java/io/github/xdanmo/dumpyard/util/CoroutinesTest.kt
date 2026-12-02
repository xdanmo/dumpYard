package io.github.xdanmo.dumpyard.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoroutinesTest {

    @Test(expected = CancellationException::class)
    fun `runCatchingCancellable rethrows CancellationException`() = runTest {
        runCatchingCancellable<Unit> {
            throw CancellationException("job cancelled")
        }
    }

    @Test
    fun `runCatchingCancellable captures regular Throwables as Result failure`() {
        val result = runCatchingCancellable { error("boom") }
        assertTrue(result.isFailure)
        assertEquals("boom", result.exceptionOrNull()?.message)
    }
}
