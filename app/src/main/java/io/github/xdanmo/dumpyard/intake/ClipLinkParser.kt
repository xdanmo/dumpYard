package io.github.xdanmo.dumpyard.intake

import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import java.net.URI

enum class ClipPlatform(val label: String) {
    INSTAGRAM("Instagram"),
    YOUTUBE("YouTube"),
}

private val IG_REEL_REGEX = Regex(
    """^/(?:[A-Za-z0-9._-]+/)?reels?/([A-Za-z0-9_-]+)(?:/.*)?$""",
    RegexOption.IGNORE_CASE,
)
private val IG_SHARE_TOKEN_REGEX = Regex("""^/share/([A-Za-z0-9_-]{4,})/?$""", RegexOption.IGNORE_CASE)
private val IG_RESERVED_REEL_SEGMENTS = setOf("audio", "effects", "templates")
private val IG_POST_REGEX = Regex("""^/p/([A-Za-z0-9_-]+)(?:/.*)?$""", RegexOption.IGNORE_CASE)
private val IG_STORY_REGEX = Regex("""^/stories/.*$""", RegexOption.IGNORE_CASE)
private val YT_SHORTS_OR_LIVE_REGEX = Regex("""^/(shorts|live)/([A-Za-z0-9_-]{6,})(?:/.*)?$""", RegexOption.IGNORE_CASE)
private val URL_IN_TEXT_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

/** Extracts the first URL inside share-sheet text (falls back to trimmed input). */
fun extractShareUrl(sharedText: String?): String {
    val clean = sharedText.orEmpty().trim()
    if (clean.isEmpty()) return ""
    val extracted = URL_IN_TEXT_REGEX.find(clean)?.value ?: clean
    return extracted.trimEnd('.', ',', ';', '!', '?', ')', ']', '>', '"', '\'')
}

/** Validates, classifies, and normalizes public Instagram Reel and YouTube Short/Video URLs. */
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
        ?: return ClipLinkStatus.Unsupported("Only public Instagram Reels, YouTube Shorts, or YouTube videos work")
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
        else -> ClipLinkStatus.Unsupported("Only public Instagram Reels, YouTube Shorts, or YouTube videos work")
    }
}

private fun classifyInstagram(path: String): ClipLinkStatus {
    if (path.startsWith("/accounts/", ignoreCase = true)) {
        return ClipLinkStatus.Unsupported(
            "Private or login-only Instagram links aren't supported — share a public Reel instead",
        )
    }
    IG_REEL_REGEX.matchEntire(path)?.let { match ->
        val id = match.groupValues[1]
        if (id.lowercase() !in IG_RESERVED_REEL_SEGMENTS) {
            return ClipLinkStatus.Ready(
                platform = ClipPlatform.INSTAGRAM,
                kind = ClipKind.Reel,
                videoId = id,
                canonicalId = "instagram:$id",
                normalizedUrl = "https://www.instagram.com/reel/$id/",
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
        IG_POST_REGEX.matches(path) -> ClipLinkStatus.Unsupported(
            "Instagram posts and carousels aren't supported yet — share a public Reel instead",
        )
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
    if (seg.matches(Regex("""[A-Za-z0-9_-]{6,}"""))) {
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

private fun classifyYouTube(path: String, rawQuery: String?): ClipLinkStatus {
    YT_SHORTS_OR_LIVE_REGEX.matchEntire(path)?.let { match ->
        val route = match.groupValues[1].lowercase()
        val id = match.groupValues[2]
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
        if (v != null && v.matches(Regex("""[A-Za-z0-9_-]{6,}"""))) {
            return ClipLinkStatus.Ready(
                platform = ClipPlatform.YOUTUBE,
                kind = ClipKind.Video,
                videoId = v,
                canonicalId = "youtube:$v",
                normalizedUrl = "https://www.youtube.com/watch?v=$v",
            )
        }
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
