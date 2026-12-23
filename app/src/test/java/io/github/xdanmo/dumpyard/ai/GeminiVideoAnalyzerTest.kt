package io.github.xdanmo.dumpyard.ai

import com.sun.net.httpserver.HttpServer
import io.github.xdanmo.dumpyard.data.DownloadErrorKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

class GeminiVideoAnalyzerTest {

    @Test
    fun `analyzeYouTubeUrl sends uploaded prompt, strict 4-field schema, and parses mentioned_items`(): Unit = runBlocking {
        var sentPayload = ""
        val transport = object : GeminiMediaTransport {
            override fun request(
                url: String,
                method: String,
                body: String?,
                headers: Map<String, String>,
            ): TransportResponse {
                assertTrue(url.contains(":generateContent"))
                assertEquals("AIzaSyTestKey1234", headers["x-goog-api-key"])
                sentPayload = body.orEmpty()
                return TransportResponse(
                    statusCode = 200,
                    body = """{"candidates":[{"content":{"parts":[{"text":"```json\n{\"title\":\"Focus System\",\"summary\":\"Explains timeboxing with a forest timer.\",\"mentioned_items\":[{\"name\":\"Forest App\",\"type\":\"app\",\"description\":\"Blocks distracting apps in 25m sprints\"}],\"tags\":[\"#focus\",\"Pomodoro\",\"deep-work\"]}\n```"}]}}]}""",
                )
            }

            override fun uploadFileBytes(uploadUrl: String, file: File): TransportResponse {
                error("YouTube direct analysis must not upload a video file")
            }
        }

        val analyzer = GeminiVideoAnalyzer(transport, pollDelayMs = 1L)
        val result = analyzer.analyzeYouTubeUrl(
            "https://www.youtube.com/watch?v=abc12345678",
            "AIzaSyTestKey1234",
            "gemini-flash-latest",
            existingTags = listOf("focus", "habits"),
        )

        assertTrue(sentPayload.contains("https://www.youtube.com/watch?v=abc12345678"))
        assertTrue(sentPayload.contains("mentioned_items"))
        assertTrue(sentPayload.contains("existing_tags"))
        assertTrue(sentPayload.contains("focus, habits"))
        assertFalse(sentPayload.contains("websites_and_links"))
        assertFalse(sentPayload.contains("transcript_summary"))
        assertTrue(result is VideoAnalysisResult.Success)
        val analysis = (result as VideoAnalysisResult.Success).analysis
        assertEquals("Focus System", analysis.title)
        assertEquals("Explains timeboxing with a forest timer.", analysis.summary)
        assertEquals(listOf("Forest App (app) — Blocks distracting apps in 25m sprints"), analysis.mentions)
        assertEquals(listOf("focus", "pomodoro", "deep-work"), analysis.tags)
    }

    @Test
    fun `analyzeVideoFile uploads temp mp4, polls ACTIVE, parses response, and deletes remote file`(): Unit = runBlocking {
        val tempFile = File.createTempFile("analyzer_test", ".mp4").apply {
            writeBytes(ByteArray(256))
            deleteOnExit()
        }
        val requests = mutableListOf<String>()
        var pollCount = 0

        val transport = object : GeminiMediaTransport {
            override fun request(
                url: String,
                method: String,
                body: String?,
                headers: Map<String, String>,
            ): TransportResponse {
                requests += "$method $url"
                return when {
                    method == "POST" && url.contains("/upload/v1beta/files") -> TransportResponse(
                        statusCode = 200,
                        body = "{}",
                        headers = mapOf("X-Goog-Upload-URL" to "https://upload.example/session-1"),
                    )
                    method == "GET" && url.endsWith("/files/vid123") -> {
                        pollCount += 1
                        val st = if (pollCount >= 2) "ACTIVE" else "PROCESSING"
                        TransportResponse(statusCode = 200, body = """{"name":"files/vid123","state":"$st"}""")
                    }
                    method == "POST" && url.contains(":generateContent") -> TransportResponse(
                        statusCode = 200,
                        body = """{"candidates":[{"content":{"parts":[{"text":"{\"title\":\"Photo Cutout Tool\",\"summary\":\"Shows one-click background removal.\",\"mentioned_items\":[{\"name\":\"remove.bg\",\"type\":\"website\",\"description\":\"not mentioned\"}],\"tags\":[\"photo\",\"cutout\"]}"}]}}]}""",
                    )
                    method == "DELETE" && url.endsWith("/files/vid123") -> TransportResponse(200, "{}")
                    else -> TransportResponse(500, "{}")
                }
            }

            override fun uploadFileBytes(uploadUrl: String, file: File): TransportResponse {
                assertEquals("https://upload.example/session-1", uploadUrl)
                return TransportResponse(
                    statusCode = 200,
                    body = """{"file":{"name":"files/vid123","uri":"https://generativelanguage.googleapis.com/v1beta/files/vid123","state":"PROCESSING"}}""",
                )
            }
        }

        val analyzer = GeminiVideoAnalyzer(transport, pollDelayMs = 1L)
        val result = analyzer.analyzeVideoFile(tempFile, "AIzaSyTestKey1234", "gemini-flash-latest")

        assertTrue(result is VideoAnalysisResult.Success)
        val analysis = (result as VideoAnalysisResult.Success).analysis
        assertEquals(listOf("remove.bg (website)"), analysis.mentions)
        assertTrue(requests.any { it.startsWith("DELETE ") && it.endsWith("/files/vid123") })
        tempFile.delete()
    }

    @Test
    fun `errors map to auth, download fallback, and scrubbed network failure`(): Unit = runBlocking {
        val secretKey = "AIzaSySuperSecret9999"
        val authTransport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>) =
                TransportResponse(401, """{"error":{"message":"Invalid key $secretKey"}}""")
            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }
        val authRes = GeminiVideoAnalyzer(authTransport).analyzeYouTubeUrl("https://www.youtube.com/watch?v=abc12345678", secretKey, "gemini-flash-latest")
        assertTrue(authRes is VideoAnalysisResult.Failure)
        assertEquals(DownloadErrorKind.GEMINI_AUTH, (authRes as VideoAnalysisResult.Failure).errorKind)
        assertFalse(authRes.canFallbackDownload)
        assertFalse(authRes.message.contains(secretKey))

        val fallbackTransport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>) =
                TransportResponse(400, """{"error":{"message":"Cannot access video URL"}}""")
            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }
        val ytFallback = GeminiVideoAnalyzer(fallbackTransport).analyzeYouTubeUrl("https://www.youtube.com/watch?v=abc12345678", secretKey, "gemini-flash-latest")
        assertTrue((ytFallback as VideoAnalysisResult.Failure).canFallbackDownload)

        val timeoutTransport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>): TransportResponse =
                throw SocketTimeoutException("timeout $secretKey")
            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }
        val netRes = GeminiVideoAnalyzer(timeoutTransport).analyzeYouTubeUrl("https://www.youtube.com/watch?v=abc12345678", secretKey, "gemini-flash-latest")
        assertEquals(DownloadErrorKind.NETWORK, (netRes as VideoAnalysisResult.Failure).errorKind)
        assertFalse(netRes.message.contains(secretKey))
    }

    @Test
    fun `429 backoff recovers, malformed json repairs once, and tags cap at 5`(): Unit = runBlocking {
        var calls = 0
        val richJson = """{"title":"Local RAG App","summary":"Runs local notes search.","mentioned_items":[{"name":"Ollama","type":"app","description":"Runs local models"}],"tags":["#RAG","AI","notes","local","search","extra6"]}"""
        val transport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>): TransportResponse {
                calls += 1
                return when (calls) {
                    1 -> TransportResponse(429, """{"error":{"message":"Rate limit"}}""")
                    2 -> TransportResponse(200, """{"candidates":[{"content":{"parts":[{"text":"{not valid json"}]}}]}""")
                    else -> TransportResponse(200, """{"candidates":[{"content":{"parts":[{"text":${org.json.JSONObject.quote(richJson)}}]}}]}""")
                }
            }
            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }

        val analyzer = GeminiVideoAnalyzer(transport, pollDelayMs = 1L, backoffDelaysMs = listOf(1L, 1L))
        val result = analyzer.analyzeYouTubeUrl("https://www.youtube.com/watch?v=abc12345678", "AIzaSyTestKey1234", "gemini-flash-latest")

        assertTrue(result is VideoAnalysisResult.Success)
        val analysis = (result as VideoAnalysisResult.Success).analysis
        assertEquals(3, calls)
        assertEquals(listOf("Ollama (app) — Runs local models"), analysis.mentions)
        assertEquals(listOf("rag", "ai", "notes", "local", "search"), analysis.tags)
    }

    @Test
    fun `503 transient failure retries, slow 10-poll ACTIVE succeeds, and upload retry recovers`(): Unit = runBlocking {
        val tempFile = File.createTempFile("analyzer_retry", ".mp4").apply {
            writeBytes(ByteArray(128))
            deleteOnExit()
        }
        var uploadAttempt = 0
        var pollCount = 0
        var genCount = 0

        val transport = object : GeminiMediaTransport {
            override fun request(
                url: String,
                method: String,
                body: String?,
                headers: Map<String, String>,
            ): TransportResponse = when {
                method == "POST" && url.contains("/upload/v1beta/files") -> {
                    uploadAttempt += 1
                    TransportResponse(200, "{}", headers = mapOf("X-Goog-Upload-URL" to "https://upload.example/s$uploadAttempt"))
                }
                method == "GET" && url.endsWith("/files/slow1") -> {
                    pollCount += 1
                    val state = if (pollCount >= 10) "ACTIVE" else "PROCESSING"
                    TransportResponse(200, """{"name":"files/slow1","state":"$state"}""")
                }
                method == "POST" && url.contains(":generateContent") -> {
                    genCount += 1
                    if (genCount == 1) {
                        TransportResponse(503, """{"error":{"message":"Service temporarily unavailable"}}""")
                    } else {
                        TransportResponse(
                            200,
                            """{"candidates":[{"content":{"parts":[{"text":"{\"title\":\"Recovered\",\"summary\":\"Worked after slow poll and 503 retry.\",\"mentioned_items\":[],\"tags\":[\"retry\"]}"}]}}]}""",
                        )
                    }
                }
                method == "DELETE" && url.endsWith("/files/slow1") -> TransportResponse(200, "{}")
                else -> TransportResponse(500, "{}")
            }

            override fun uploadFileBytes(uploadUrl: String, file: File): TransportResponse {
                if (uploadUrl.endsWith("/s1")) {
                    return TransportResponse(502, "{}")
                }
                return TransportResponse(
                    200,
                    """{"file":{"name":"files/slow1","uri":"https://generativelanguage.googleapis.com/v1beta/files/slow1","state":"PROCESSING"}}""",
                )
            }
        }

        val analyzer = GeminiVideoAnalyzer(transport, pollDelayMs = 1L, backoffDelaysMs = listOf(1L, 1L, 1L))
        val res = analyzer.analyzeVideoFile(tempFile, "AIzaSyTestKey1234", "gemini-flash-latest")
        assertTrue(res is VideoAnalysisResult.Success)
        assertEquals(2, uploadAttempt)
        assertEquals(10, pollCount)
        assertEquals(2, genCount)
        tempFile.delete()
    }

    @Test
    fun `gemini 400 size and duration limit errors map to unsupported without download fallback`(): Unit = runBlocking {
        val transport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>) =
                TransportResponse(400, """{"error":{"message":"Video exceeds the maximum duration allowed"}}""")
            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }
        val res = GeminiVideoAnalyzer(transport, backoffDelaysMs = listOf(1L)).analyzeYouTubeUrl(
            "https://www.youtube.com/watch?v=abc1234567878",
            "AIzaSyTestKey1234",
            "gemini-flash-latest",
        )
        assertTrue(res is VideoAnalysisResult.Failure)
        val failure = res as VideoAnalysisResult.Failure
        assertEquals(DownloadErrorKind.UNSUPPORTED, failure.errorKind)
        assertFalse(failure.canFallbackDownload)
        assertTrue(failure.message.contains("size or duration", ignoreCase = true))
    }

    @Test
    fun `gemini 429 limit 0 quota errors fail fast without retry`(): Unit = runBlocking {
        var calls = 0
        val transport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>): TransportResponse {
                calls += 1
                return TransportResponse(
                    429,
                    """{"error":{"code":429,"message":"Quota exceeded for metric 'Generate Content API' and limit: 0"}}""",
                )
            }

            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }
        val res = GeminiVideoAnalyzer(transport, backoffDelaysMs = listOf(1L, 1L)).analyzeYouTubeUrl(
            "https://www.youtube.com/watch?v=abc12345678",
            "AIzaSyTestKey1234",
            "gemini-3.8-flash",
        )
        assertTrue(res is VideoAnalysisResult.Failure)
        assertEquals(DownloadErrorKind.GEMINI_QUOTA, (res as VideoAnalysisResult.Failure).errorKind)
        assertEquals(1, calls)
    }

    @Test
    fun `gemini 400 API_KEY_INVALID maps to GEMINI_AUTH without download fallback`(): Unit = runBlocking {
        val transport = object : GeminiMediaTransport {
            override fun request(url: String, method: String, body: String?, headers: Map<String, String>) =
                TransportResponse(400, """{"error":{"code":400,"message":"API_KEY_INVALID: API key not valid."}}""")
            override fun uploadFileBytes(uploadUrl: String, file: File) = TransportResponse(500, "{}")
        }
        val res = GeminiVideoAnalyzer(transport, backoffDelaysMs = listOf(1L)).analyzeYouTubeUrl(
            "https://www.youtube.com/watch?v=abc12345678",
            "AIzaSyTestKey1234",
            "gemini-flash-latest",
        )
        assertTrue(res is VideoAnalysisResult.Failure)
        val failure = res as VideoAnalysisResult.Failure
        assertEquals(DownloadErrorKind.GEMINI_AUTH, failure.errorKind)
        assertFalse(failure.canFallbackDownload)
    }

    @Test
    fun `HttpMediaTransport handles request headers, streaming SSE cancellation, and file upload`(): Unit = runBlocking {
        var uploadedHeaders: Map<String, String> = emptyMap()
        var uploadedBytes: ByteArray = ByteArray(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/ok") { ex ->
                val body = "hello".toByteArray()
                ex.responseHeaders.add("X-Test-Resp", "yes")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            createContext("/sse") { ex ->
                ex.responseHeaders.add("Content-Type", "text/event-stream")
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { out ->
                    out.write("data: {\"text\":\"one\"}\n\n".toByteArray())
                    out.flush()
                    Thread.sleep(500)
                }
            }
            createContext("/upload") { ex ->
                uploadedHeaders = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.firstOrNull().orEmpty() }
                uploadedBytes = ex.requestBody.readBytes()
                val resp = """{"file":{"name":"files/up1"}}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            start()
        }
        val base = "http://127.0.0.1:${server.address.port}"
        val transport = HttpMediaTransport(connectTimeoutMs = 2_000, readTimeoutMs = 2_000)
        val tmpFile = File.createTempFile("http_up", ".mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        try {
            val reqResp = transport.request("$base/ok", "GET", null, emptyMap())
            assertEquals(200, reqResp.statusCode)
            assertEquals("hello", reqResp.body)
            assertEquals("yes", reqResp.headers.entries.firstOrNull { it.key.equals("X-Test-Resp", ignoreCase = true) }?.value)

            val upResp = transport.uploadFileBytes("$base/upload", tmpFile)
            assertEquals(200, upResp.statusCode)
            assertEquals("upload, finalize", uploadedHeaders["x-goog-upload-command"])
            assertEquals(4, uploadedBytes.size)

            val lines = mutableListOf<String>()
            val job = launch {
                try {
                    transport.streamRequest("$base/sse", "{}", emptyMap()) { line ->
                        if (line.startsWith("data:")) lines += line
                    }
                } catch (_: CancellationException) {
                }
            }
            val deadline = System.currentTimeMillis() + 2_000L
            while (lines.isEmpty() && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(15)
            }
            job.cancel()
            job.join()
            assertEquals(1, lines.size)
        } finally {
            tmpFile.delete()
            server.stop(0)
        }
    }
}
