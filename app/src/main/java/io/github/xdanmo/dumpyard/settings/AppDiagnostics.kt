package io.github.xdanmo.dumpyard.settings

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Rolling in-memory diagnostic log that scrubs API keys and cookie tokens before storage or copy. */
object AppDiagnostics {
    private const val MAX_LINES = 150
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val keyRegex = Regex("""AIza[0-9A-Za-z_-]{10,}""")
    private val sessionRegex = Regex("""(sessionid|csrftoken|ds_user_id)\s*[:=]\s*[^\s;]+""", RegexOption.IGNORE_CASE)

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
        text = sessionRegex.replace(text, "$1=[REDACTED]")
        return text
    }
}
