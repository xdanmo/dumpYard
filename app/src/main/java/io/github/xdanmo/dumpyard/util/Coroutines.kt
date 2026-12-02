package io.github.xdanmo.dumpyard.util

import kotlinx.coroutines.CancellationException

/** Runs [block] while always letting coroutine [CancellationException] propagate. */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
