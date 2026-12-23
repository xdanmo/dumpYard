package io.github.xdanmo.dumpyard.intake

import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

enum class ClipPlatform(val label: String) {
    INSTAGRAM("Instagram"),
    YOUTUBE("YouTube"),
}

private val IG_REEL_REGEX = Regex(
    """^/(?:[A-Za-z0-9._-]+/)?(reels?|tv|p)/([A-Za-z0-9_-]+)(?:/.*)?$""",
    RegexOption.IGNORE_CASE,
)
private val IG_SHARE_TOKEN_REGEX = Regex("""^/share/([A-Za-z0-9_-]{4,})/?$""", RegexOption.IGNORE_CASE)
private val IG_RESERVED_REEL_SEGMENTS = setOf("audio", "effects", "templates")
private val IG_STORY_REGEX = Regex("""^/stories/.*$""", RegexOption.IGNORE_CASE)

private val YT_ID_REGEX = Regex("""[A-Za-z0-9_-]{11}""")
private val YT_PATH_ROUTE_REGEX = Regex("""^/(shorts|live|embed|v)/([A-Za-z0-9_-]+)(?:/.*)?$""", RegexOption.IGNORE_CASE)
private val YT_NOCOOKIE_EMBED_REGEX = Regex("""^/embed/([A-Za-z0-9_-]+)(?:/.*)?$""", RegexOption.IGNORE_CASE)
private val URL_IN_TEXT_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

private val IG_ALLOWED_HOSTS = setOf("instagram.com", "www.instagram.com", "m.instagram.com", "instagr.am")

/**
 * Extracts the first URL inside share-sheet text, stripping sentence punctuation while preserving
 * balanced closing brackets/parentheses belonging to query parameters.
 */
fun extractShareUrl(sharedText: String?): String {
    val clean = sharedText.orEmpty().trim()
    if (clean.isEmpty()) return ""
    var extracted = URL_IN_TEXT_REGEX.find(clean)?.value ?: clean
    while (extracted.isNotEmpty()) {
        val last = extracted.last()
        val shouldStrip = when (last) {
            '.', ',', ';', '!', '?', '"', '\'' -> true
            ')' -> extracted.count { it == ')' } > extracted.count { it == '(' }
            ']' -> extracted.count { it == ']' } > extracted.count { it == '[' }
            '>' -> extracted.count { it == '>' } > extracted.count { it == '<' }
            else -> false
        }
        if (!shouldStrip) break
        extracted = extracted.dropLast(1)
    }
    return extracted
}

/** Follows up to 3 Instagram HTTP redirects manually so `/share/` URLs resolve to real Reel/Post URLs. */
internal fun resolveInstagramShareRedirect(
    shareUrl: String,
    connectionFactory: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
): String? {
    var currentUrl = shareUrl
    repeat(3) {
        val uri = runCatching { URI(currentUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in IG_ALLOWED_HOSTS) return null

        val conn = connectionFactory(currentUrl).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = 2_500
            readTimeout = 2_500
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
        }
        try {
            val code = conn.responseCode
            if (code !in 300..399) return null
            val location = conn.getHeaderField("Location")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val resolved = uri.resolve(location).toString()
            val resolvedHost = runCatching { URI(resolved).host?.lowercase() }.getOrNull() ?: return null
            if (resolvedHost !in IG_ALLOWED_HOSTS) return null

            val candidateStatus = classifyClipLink(resolved)
            if (candidateStatus is ClipLinkStatus.Ready && !candidateStatus.canonicalId.startsWith("instagram:share_")) {
                return candidateStatus.normalizedUrl
            }
            currentUrl = resolved
        } finally {
            conn.disconnect()
        }
    }
    return null
}

/** Validates, classifies, and normalizes public Instagram and YouTube video URLs synchronously. */
fun classifyClipLink(rawUrl: String): ClipLinkStatus {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return ClipLinkStatus.Empty
    if (trimmed.any { it.isWhitespace() }) {
        return ClipLinkStatus.Unsupported("Links cannot contain spaces or line breaks")
    }

    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        "https://$trimmed"
    }

    val uri = runCatching { URI(withScheme) }.getOrNull()
        ?: return ClipLinkStatus.Unsupported("Only public Instagram Reels/posts, YouTube Shorts, or YouTube videos work")
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") {
        return ClipLinkStatus.Unsupported("Only web http/https links are supported")
    }
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return ClipLinkStatus.Unsupported(
        "Link is missing a valid website domain",
    )
    val path = (uri.path ?: "").ifEmpty { "/" }

    return when {
        host == "instagram.com" || host == "instagr.am" -> classifyInstagram(path)
        host == "youtu.be" -> classifyYoutuBe(path)
        host == "youtube.com" || host == "music.youtube.com" -> classifyYouTube(path, uri.rawQuery)
        host == "youtube-nocookie.com" -> classifyYouTubeNoCookie(path)
        else -> ClipLinkStatus.Unsupported("Only public Instagram Reels/posts, YouTube Shorts, or YouTube videos work")
    }
}

private fun classifyInstagram(path: String): ClipLinkStatus {
    if (path.startsWith("/accounts/", ignoreCase = true)) {
        return ClipLinkStatus.Unsupported(
            "Private or login-only Instagram links aren't supported — share a public Reel instead",
        )
    }
    IG_REEL_REGEX.matchEntire(path)?.let { match ->
        val route = match.groupValues[1].lowercase()
        val id = match.groupValues[2]
        if (id.lowercase() !in IG_RESERVED_REEL_SEGMENTS) {
            val canonicalPathSegment = when {
                route == "p" -> "p"
                route == "tv" -> "tv"
                else -> "reel"
            }
            return ClipLinkStatus.Ready(
                platform = ClipPlatform.INSTAGRAM,
                kind = ClipKind.Reel,
                videoId = id,
                canonicalId = "instagram:$id",
                normalizedUrl = "https://www.instagram.com/$canonicalPathSegment/$id/",
            )
        }
    }
    IG_SHARE_TOKEN_REGEX.matchEntire(path)?.let { match ->
        val token = match.groupValues[1]
        return ClipLinkStatus.Ready(
            platform = ClipPlatform.INSTAGRAM,
            kind = ClipKind.Reel,
            videoId = token,
            canonicalId = "instagram:share_$token",
            normalizedUrl = "https://www.instagram.com/share/$token/",
        )
    }
    return when {
        IG_STORY_REGEX.matches(path) -> ClipLinkStatus.Unsupported(
            "Instagram Stories expire and aren't supported — share a public Reel instead",
        )
        else -> ClipLinkStatus.Unsupported(
            "Instagram profiles and feeds aren't supported — open a public Reel and share its link",
        )
    }
}

private fun classifyYoutuBe(path: String): ClipLinkStatus {
    val seg = path.trimStart('/').substringBefore('/')
    if (YT_ID_REGEX.matches(seg)) {
        return ClipLinkStatus.Ready(
            platform = ClipPlatform.YOUTUBE,
            kind = ClipKind.Video,
            videoId = seg,
            canonicalId = "youtube:$seg",
            normalizedUrl = "https://www.youtube.com/watch?v=$seg",
        )
    }
    return ClipLinkStatus.Unsupported("Only public YouTube Shorts or videos work")
}

private fun classifyYouTubeNoCookie(path: String): ClipLinkStatus {
    YT_NOCOOKIE_EMBED_REGEX.matchEntire(path)?.let { match ->
        val id = match.groupValues[1]
        if (YT_ID_REGEX.matches(id)) {
            return ClipLinkStatus.Ready(
                platform = ClipPlatform.YOUTUBE,
                kind = ClipKind.Video,
                videoId = id,
                canonicalId = "youtube:$id",
                normalizedUrl = "https://www.youtube.com/watch?v=$id",
            )
        }
    }
    return ClipLinkStatus.Unsupported("Only public YouTube Shorts or videos work")
}

private fun classifyYouTube(path: String, rawQuery: String?): ClipLinkStatus {
    if (path.startsWith("/clip/", ignoreCase = true) || path.equals("/clip", ignoreCase = true)) {
        return ClipLinkStatus.Unsupported(
            "YouTube clips aren't supported — open the full Short or video and share that link",
        )
    }
    YT_PATH_ROUTE_REGEX.matchEntire(path)?.let { match ->
        val route = match.groupValues[1].lowercase()
        val id = match.groupValues[2]
        if (!YT_ID_REGEX.matches(id)) {
            return ClipLinkStatus.Unsupported("Invalid YouTube video ID — expected an 11-character video link")
        }
        val kind = if (route == "shorts") ClipKind.Short else ClipKind.Video
        val normalized = if (route == "shorts") {
            "https://www.youtube.com/shorts/$id"
        } else {
            "https://www.youtube.com/watch?v=$id"
        }
        return ClipLinkStatus.Ready(
            platform = ClipPlatform.YOUTUBE,
            kind = kind,
            videoId = id,
            canonicalId = "youtube:$id",
            normalizedUrl = normalized,
        )
    }
    if (path == "/watch" || path == "/watch/") {
        val v = queryParam(rawQuery, "v")
        if (v != null && YT_ID_REGEX.matches(v)) {
            return ClipLinkStatus.Ready(
                platform = ClipPlatform.YOUTUBE,
                kind = ClipKind.Video,
                videoId = v,
                canonicalId = "youtube:$v",
                normalizedUrl = "https://www.youtube.com/watch?v=$v",
            )
        }
        return ClipLinkStatus.Unsupported("Only public YouTube Shorts or videos with a valid 11-character ID work")
    }
    return when {
        path.startsWith("/playlist", ignoreCase = true) ||
            path.startsWith("/@", ignoreCase = true) ||
            path.startsWith("/channel/", ignoreCase = true) ||
            path.startsWith("/c/", ignoreCase = true) ||
            path.startsWith("/user/", ignoreCase = true) -> ClipLinkStatus.Unsupported(
            "YouTube channels and playlists aren't supported — open a Short or video and share that link",
        )
        else -> ClipLinkStatus.Unsupported("Only public YouTube Shorts or videos work")
    }
}

private fun queryParam(rawQuery: String?, key: String): String? {
    if (rawQuery.isNullOrBlank()) return null
    return rawQuery.split('&').firstNotNullOfOrNull { pair ->
        val idx = pair.indexOf('=')
        if (idx > 0 && pair.substring(0, idx) == key) pair.substring(idx + 1).takeIf { it.isNotBlank() } else null
    }
}
