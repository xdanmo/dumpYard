package io.github.xdanmo.dumpyard.settings

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Rolling in-memory diagnostic log that scrubs API keys, headers, tokens, cookies, and URL queries. */
object AppDiagnostics {
    private const val MAX_LINES = 150
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val keyRegex = Regex("""AIza[0-9A-Za-z_-]{15,}""")
    private val apiKeyHeaderRegex = Regex("""(?i)\b(x-goog-api-key)\s*[:=]\s*[^\s,;]+""")
    private val authBearerRegex = Regex("""(?i)\b(authorization\s*:\s*)?Bearer\s+[^\s,;]+""")
    private val cookieHeaderRegex = Regex("""(?i)\b(cookie|set-cookie)\s*:\s*[^\r\n]+""")
    private val netscapeLineRegex = Regex(
        """(?im)^(?:#HttpOnly_)?\S+\t(?:TRUE|FALSE)\t\S+\t(?:TRUE|FALSE)\t\d+\t[^\t\r\n]+\t[^\r\n]+$""",
    )
    private val sessionCookieRegex = Regex(
        """(?i)\b(sessionid|csrftoken|ds_user_id|mid|ig_did|rur|datr|sb|c_user|xs|SAPISID|__Secure-[A-Za-z0-9_-]+|LOGIN_INFO|SID|HSID|SSID|APISID)\s*[:=]\s*[^\s;,"\r\n]+""",
    )
    private val sensitiveQueryParamRegex = Regex("""(?i)([?&])(key|token|sig)=([^&\s]+)""")
    private val urlWithQueryRegex = Regex("""https?://[^\s<>"']+\?[^\s<>"']+""")
    private val ytWatchRegex = Regex("""https?://(?:[\w-]+\.)?(?:youtube\.com|youtube-nocookie\.com)/watch\?""", RegexOption.IGNORE_CASE)
    private val ytVideoParamRegex = Regex("""(?:^|&)v=([A-Za-z0-9_-]{6,})""")

    @Synchronized
    fun log(tag: String, message: String, secret: String? = null) {
        val ts = timeFmt.format(Date())
        val safeMsg = scrub(message, secret).replace('\n', ' ').take(240)
        if (lines.size >= MAX_LINES) {
            lines.removeFirst()
        }
        lines.addLast("$ts [$tag] $safeMsg")
    }

    fun logError(tag: String, t: Throwable, secret: String? = null) {
        val kind = t::class.simpleName ?: "Throwable"
        log(tag, "$kind: ${t.message.orEmpty()}", secret = secret)
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    @Synchronized
    fun clear() {
        lines.clear()
    }

    fun formatReport(
        appVersion: String,
        modelName: String,
        ytdlpVersion: String?,
        clipCount: Int,
        failedCount: Int,
    ): String = buildString {
        appendLine("dumpYard diagnostics")
        appendLine("Version: $appVersion | Model: $modelName | yt-dlp: ${ytdlpVersion ?: "bundled"}")
        appendLine("Library: $clipCount clips ($failedCount failed)")
        appendLine("Recent events:")
        val entries = snapshot()
        if (entries.isEmpty()) {
            appendLine("  (none recorded this session)")
        } else {
            entries.forEach { appendLine("  $it") }
        }
    }

    internal fun scrub(raw: String, secret: String? = null): String {
        var text = raw
        val trimmed = secret?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            text = text.replace(trimmed, "[REDACTED]")
        }
        text = keyRegex.replace(text, "[REDACTED_KEY]")
        text = authBearerRegex.replace(text) { match ->
            val prefix = match.groupValues[1]
            "${prefix}Bearer [REDACTED]"
        }
        text = apiKeyHeaderRegex.replace(text, "$1=[REDACTED]")
        text = cookieHeaderRegex.replace(text, "$1: [REDACTED]")
        text = netscapeLineRegex.replace(text, "[REDACTED_COOKIE_LINE]")
        text = sessionCookieRegex.replace(text, "$1=[REDACTED]")
        text = sensitiveQueryParamRegex.replace(text, "$1$2=[REDACTED]")
        text = urlWithQueryRegex.replace(text) { match ->
            val fullUrl = match.value
            val qIdx = fullUrl.indexOf('?')
            val base = fullUrl.substring(0, qIdx)
            val query = fullUrl.substring(qIdx + 1)
            if (ytWatchRegex.containsMatchIn(fullUrl)) {
                val vid = ytVideoParamRegex.find(query)?.groupValues?.get(1)
                if (vid != null) "$base?v=$vid" else base
            } else {
                base
            }
        }
        return text
    }
}
