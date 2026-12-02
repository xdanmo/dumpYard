package io.github.xdanmo.dumpyard.ai

import io.github.xdanmo.dumpyard.settings.AppPreferences
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

sealed interface KeyTestResult {
    data class Valid(val model: String, val warning: String? = null) : KeyTestResult
    data class InvalidKey(val detail: String) : KeyTestResult
    data class ModelUnavailable(val model: String, val detail: String) : KeyTestResult
    data class QuotaExceeded(val detail: String) : KeyTestResult
    data object NoInternet : KeyTestResult
    data class ServiceError(val statusCode: Int, val detail: String) : KeyTestResult
}

internal data class HttpOutcome(val statusCode: Int, val body: String)

/** Verifies a Gemini API key with a minimal generateContent request and strict timeouts. */
class GeminiKeyTester internal constructor(
    private val retryDelaysMs: List<Long> = listOf(1_000L, 2_000L),
    private val sendRequest: (url: String, method: String, body: String?, apiKey: String) -> HttpOutcome,
) {
    internal constructor(
        sendRequest: (url: String, method: String, body: String?, apiKey: String) -> HttpOutcome,
    ) : this(listOf(1_000L, 2_000L), sendRequest)

    constructor() : this(listOf(1_000L, 2_000L), ::executeHttpRequest)

    suspend fun testKey(rawKey: String, model: String): KeyTestResult =
        withContext(Dispatchers.IO) {
            val key = rawKey.trim()
            val cleanModel = model.trim().removePrefix("models/")
            validateKeyFormat(key)?.let { reason ->
                return@withContext KeyTestResult.InvalidKey(reason)
            }
            validateModelName(cleanModel)?.let { reason ->
                return@withContext KeyTestResult.ModelUnavailable(
                    model = cleanModel,
                    detail = reason,
                )
            }

            try {
                val encodedModel = URLEncoder.encode(cleanModel, Charsets.UTF_8.name())
                val generateUrl =
                    "https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent"
                val payload = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", "Reply OK")),
                            ),
                        ),
                    )
                    put("generationConfig", JSONObject().put("maxOutputTokens", 4))
                }.toString()

                val first = withTransientRetry(
                    delaysMs = retryDelaysMs,
                    retryStatuses = setOf(500, 502, 504),
                ) {
                    val out = sendRequest(generateUrl, "POST", payload, key)
                    TransportResponse(out.statusCode, out.body)
                }
                val outcome = HttpOutcome(first.statusCode, first.body)
                if (outcome.statusCode == 503) {
                    // Model capacity spikes (503) shouldn't block key setup; confirm key auth via models.list.
                    val listResp = withTransientRetry(
                        delaysMs = retryDelaysMs,
                        retryStatuses = setOf(500, 502, 504),
                    ) {
                        val out = sendRequest(
                            "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1",
                            "GET",
                            null,
                            key,
                        )
                        TransportResponse(out.statusCode, out.body)
                    }
                    val listOutcome = HttpOutcome(listResp.statusCode, listResp.body)
                    return@withContext if (listOutcome.statusCode in 200..299) {
                        KeyTestResult.Valid(
                            model = cleanModel,
                            warning = "API key verified, though $cleanModel is temporarily experiencing high demand (503). You can continue or switch models in Settings.",
                        )
                    } else {
                        classifyGeminiResponse(listOutcome.statusCode, listOutcome.body, cleanModel, key)
                    }
                }
                classifyGeminiResponse(outcome.statusCode, outcome.body, cleanModel, key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnknownHostException) {
                KeyTestResult.NoInternet
            } catch (_: ConnectException) {
                KeyTestResult.NoInternet
            } catch (_: NoRouteToHostException) {
                KeyTestResult.NoInternet
            } catch (_: SocketTimeoutException) {
                KeyTestResult.NoInternet
            } catch (e: IOException) {
                KeyTestResult.ServiceError(
                    statusCode = -1,
                    detail = scrubSecret(e.message ?: "Network error while checking key.", key),
                )
            } catch (e: Exception) {
                KeyTestResult.ServiceError(
                    statusCode = -1,
                    detail = scrubSecret(e.message ?: "Unable to verify key.", key),
                )
            }
        }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000

        private fun executeHttpRequest(
            url: String,
            method: String,
            body: String?,
            apiKey: String,
        ): HttpOutcome {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("x-goog-api-key", apiKey)
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    }
                }
                if (body != null) {
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return HttpOutcome(code, text)
            } finally {
                conn?.disconnect()
            }
        }
    }
}

internal fun classifyGeminiResponse(
    statusCode: Int,
    responseBody: String,
    model: String,
    rawKey: String,
): KeyTestResult {
    if (statusCode in 200..299) {
        return KeyTestResult.Valid(model)
    }

    val apiMessage = extractErrorMessage(responseBody)
    val safeMessage = scrubSecret(apiMessage, rawKey)
    val lower = safeMessage.lowercase()

    return when {
        statusCode == 429 || "quota" in lower || "rate limit" in lower -> {
            val base = safeMessage.ifBlank { "Quota exceeded for $model. Try again shortly." }
            val withHint = if (!model.equals(AppPreferences.DEFAULT_MODEL, ignoreCase = true)) {
                "$base Try switching to ${AppPreferences.DEFAULT_MODEL}."
            } else {
                base
            }
            KeyTestResult.QuotaExceeded(withHint)
        }
        statusCode == 404 ->
            KeyTestResult.ModelUnavailable(
                model = model,
                detail = safeMessage.ifBlank { "Model \"$model\" was not found." },
            )
        statusCode == 401 || statusCode == 403 ||
            (statusCode == 400 && ("api key" in lower || "api_key" in lower || "invalid" in lower)) ->
            KeyTestResult.InvalidKey(
                safeMessage.ifBlank { "Gemini rejected this API key." },
            )
        else ->
            KeyTestResult.ServiceError(
                statusCode = statusCode,
                detail = safeMessage.ifBlank { "Gemini returned HTTP $statusCode." },
            )
    }
}

private fun extractErrorMessage(responseBody: String): String {
    if (responseBody.isBlank()) return ""
    return runCatching {
        JSONObject(responseBody).optJSONObject("error")?.optString("message").orEmpty()
    }.getOrDefault("")
}

internal fun validateKeyFormat(trimmedKey: String): String? {
    if (trimmedKey.isEmpty()) return "Paste your Gemini API key first."
    // HTTP header values reject control chars, line breaks, and non-ASCII characters.
    if (trimmedKey.any { it.code !in 0x21..0x7E }) {
        return "API keys cannot contain spaces, line breaks, or special characters."
    }
    return null
}

internal fun validateModelName(rawModel: String?): String? {
    val clean = rawModel.orEmpty().trim().removePrefix("models/")
    if (clean.isEmpty() || clean.any { it.code !in 0x21..0x7E }) {
        return "Model name must be a non-empty identifier without spaces."
    }
    return null
}

internal fun scrubSecret(text: String, secret: String): String {
    val trimmed = secret.trim()
    if (trimmed.isEmpty()) return text
    return text.replace(trimmed, "[REDACTED]")
}
