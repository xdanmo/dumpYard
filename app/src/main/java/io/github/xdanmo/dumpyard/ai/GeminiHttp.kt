package io.github.xdanmo.dumpyard.ai

import io.github.xdanmo.dumpyard.settings.AppDiagnostics
import kotlinx.coroutines.delay
import java.io.IOException
import java.net.UnknownHostException

internal val DEFAULT_TRANSIENT_HTTP_STATUSES = setOf(500, 502, 503, 504)

/**
 * Retries transient IOExceptions (except UnknownHostException) and selected server/rate-limit status codes
 * using cancellable coroutine delays.
 */
internal suspend fun withTransientRetry(
    delaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L),
    retryStatuses: Set<Int> = DEFAULT_TRANSIENT_HTTP_STATUSES,
    canRetryResponse: (TransportResponse) -> Boolean = { true },
    block: suspend () -> TransportResponse,
): TransportResponse {
    var attempt = 0
    while (true) {
        try {
            val resp = block()
            if (resp.statusCode in retryStatuses && attempt < delaysMs.size && canRetryResponse(resp)) {
                val waitMs = delaysMs[attempt]
                AppDiagnostics.log("Gemini", "HTTP ${resp.statusCode}, retrying in ${waitMs}ms")
                delay(waitMs)
                attempt += 1
                continue
            }
            return resp
        } catch (e: IOException) {
            if (e is UnknownHostException || attempt >= delaysMs.size) throw e
            val waitMs = delaysMs[attempt]
            AppDiagnostics.log("Gemini", "${e::class.simpleName}, retrying in ${waitMs}ms")
            delay(waitMs)
            attempt += 1
        }
    }
}
