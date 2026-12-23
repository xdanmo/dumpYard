package io.github.xdanmo.dumpyard.intake

import com.sun.net.httpserver.HttpServer
import io.github.xdanmo.dumpyard.library.ClipKind
import io.github.xdanmo.dumpyard.library.ClipLinkStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL

class ClipLinkParserTest {

    private data class ReadyCase(
        val input: String,
        val expectedCanonicalId: String,
        val expectedKind: ClipKind,
        val expectedNormalizedUrl: String,
    )

    @Test
    fun `table-driven suite covers 60+ URL shapes, ID lengths, punctuation trimming, and rejections`() {
        val validCases = listOf(
            // Instagram reels & variants
            ReadyCase("https://www.instagram.com/reel/Cx2k9Ab/", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("http://instagram.com/reel/Cx2k9Ab/?igsh=xyz", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("instagram.com/reels/Cx2k9Ab", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("https://m.instagram.com/reel/Cx2k9Ab/", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("https://www.instagram.com/nasa/reel/Cx2k9Ab/?utm_source=ig", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("https://www.instagram.com/user.name_1/reels/Cx2k9Ab/", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("https://www.instagram.com/tv/TvVid9988/?igsh=1", "instagram:TvVid9988", ClipKind.Reel, "https://www.instagram.com/tv/TvVid9988/"),
            ReadyCase("https://m.instagram.com/tv/TvVid9988", "instagram:TvVid9988", ClipKind.Reel, "https://www.instagram.com/tv/TvVid9988/"),
            ReadyCase("https://www.instagram.com/p/PostVid123/", "instagram:PostVid123", ClipKind.Reel, "https://www.instagram.com/p/PostVid123/"),
            ReadyCase("https://instagram.com/creator/p/PostVid123/?img_index=1", "instagram:PostVid123", ClipKind.Reel, "https://www.instagram.com/p/PostVid123/"),
            ReadyCase("https://instagr.am/reel/Cx2k9Ab/", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("https://www.instagram.com/share/reel/Cx2k9Ab/", "instagram:Cx2k9Ab", ClipKind.Reel, "https://www.instagram.com/reel/Cx2k9Ab/"),
            ReadyCase("https://www.instagram.com/share/Token1234/", "instagram:share_Token1234", ClipKind.Reel, "https://www.instagram.com/share/Token1234/"),
            ReadyCase("https://m.instagram.com/share/BA9876xyz?igsh=123", "instagram:share_BA9876xyz", ClipKind.Reel, "https://www.instagram.com/share/BA9876xyz/"),

            // YouTube 11-char ID shapes
            ReadyCase("https://www.youtube.com/shorts/dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ClipKind.Short, "https://www.youtube.com/shorts/dQw4w9WgXcQ"),
            ReadyCase("https://m.youtube.com/shorts/dQw4w9WgXcQ?feature=share", "youtube:dQw4w9WgXcQ", ClipKind.Short, "https://www.youtube.com/shorts/dQw4w9WgXcQ"),
            ReadyCase("https://youtube.com/shorts/abc_DEF-123/", "youtube:abc_DEF-123", ClipKind.Short, "https://www.youtube.com/shorts/abc_DEF-123"),
            ReadyCase("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://m.youtube.com/watch?si=abc&v=dQw4w9WgXcQ&t=42s", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://www.youtube.com/watch/?v=dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://youtu.be/dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://youtu.be/dQw4w9WgXcQ?si=tracking", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://youtu.be/dQw4w9WgXcQ/extra", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("https://www.youtube.com/live/Live_123456?si=1", "youtube:Live_123456", ClipKind.Video, "https://www.youtube.com/watch?v=Live_123456"),
            ReadyCase("https://www.youtube.com/embed/Emb_1234567", "youtube:Emb_1234567", ClipKind.Video, "https://www.youtube.com/watch?v=Emb_1234567"),
            ReadyCase("https://www.youtube.com/v/LegacyV1234", "youtube:LegacyV1234", ClipKind.Video, "https://www.youtube.com/watch?v=LegacyV1234"),
            ReadyCase("https://www.youtube-nocookie.com/embed/NoCook12345?rel=0", "youtube:NoCook12345", ClipKind.Video, "https://www.youtube.com/watch?v=NoCook12345"),
            ReadyCase("youtube.com/embed/dQw4w9WgXcQ", "youtube:dQw4w9WgXcQ", ClipKind.Video, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            ReadyCase("  https://www.youtube.com/watch?v=AbCdEfGhIjK  ", "youtube:AbCdEfGhIjK", ClipKind.Video, "https://www.youtube.com/watch?v=AbCdEfGhIjK"),
        )

        val unsupportedUrls = listOf(
            // Non-11 YouTube IDs (short or over-long)
            "https://www.youtube.com/watch?v=short",
            "https://www.youtube.com/watch?v=10charid10",
            "https://www.youtube.com/watch?v=12charid1234",
            "https://youtu.be/tooShort",
            "https://youtu.be/twelveChars1",
            "https://www.youtube.com/shorts/short5",
            "https://www.youtube.com/shorts/twelveChars1",
            "https://www.youtube.com/live/short1",
            "https://www.youtube.com/embed/short1",
            "https://www.youtube.com/v/short1",
            "https://www.youtube-nocookie.com/embed/short1",
            "https://www.youtube-nocookie.com/watch?v=dQw4w9WgXcQ",
            // Unsupported YouTube routes
            "https://www.youtube.com/playlist?list=PL12345",
            "https://www.youtube.com/@mkbhd",
            "https://www.youtube.com/channel/UC12345",
            "https://www.youtube.com/c/creator",
            "https://www.youtube.com/user/olduser",
            "https://www.youtube.com/clip/UgkxClip12345",
            // Unsupported Instagram routes
            "https://www.instagram.com/stories/user/123456/",
            "https://www.instagram.com/nasa/",
            "https://www.instagram.com/accounts/login/",
            "https://www.instagram.com/reels/audio/12345/",
            "https://www.instagram.com/reels/effects/12345/",
            "https://www.instagram.com/reels/templates/12345/",
            "https://www.instagram.com/reel/",
            "https://www.instagram.com/share/a/",
            // Security / non-http / unknown hosts / whitespace
            "javascript:alert(1)",
            "file:///sdcard/video.mp4",
            "intent://scan/#Intent;end",
            "ftp://youtube.com/watch?v=dQw4w9WgXcQ",
            "https://evil.example/?next=https://instagram.com/reel/Cx2k9Ab/",
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
            "https://instagram.com/reel/Cx2k9Ab extra",
            "https://tiktok.com/@user/video/12345",
            "not a url at all",
        )

        val extractionCases = listOf(
            "Watch this (https://www.instagram.com/reel/AbC123/)!" to "https://www.instagram.com/reel/AbC123/",
            "Check <https://www.youtube.com/shorts/dQw4w9WgXcQ?si=1>." to "https://www.youtube.com/shorts/dQw4w9WgXcQ?si=1",
            "See [https://www.youtube.com/watch?v=dQw4w9WgXcQ]," to "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "Balanced params: https://www.youtube.com/watch?v=ABC123DEF45&x=(a)" to "https://www.youtube.com/watch?v=ABC123DEF45&x=(a)",
            "Wrapped balanced: (https://www.youtube.com/watch?v=ABC123DEF45&x=(a))" to "https://www.youtube.com/watch?v=ABC123DEF45&x=(a)",
            "Quoted \"https://youtu.be/dQw4w9WgXcQ\"?" to "https://youtu.be/dQw4w9WgXcQ",
        )

        val totalCases = validCases.size + unsupportedUrls.size + extractionCases.size + 1 // +1 Empty
        assertTrue("Expected >= 60 table cases, got $totalCases", totalCases >= 60)

        validCases.forEach { tc ->
            val res = classifyClipLink(tc.input)
            assertTrue("Expected Ready for ${tc.input}, got $res", res is ClipLinkStatus.Ready)
            val ready = res as ClipLinkStatus.Ready
            assertEquals("canonicalId for ${tc.input}", tc.expectedCanonicalId, ready.canonicalId)
            assertEquals("kind for ${tc.input}", tc.expectedKind, ready.kind)
            assertEquals("normalizedUrl for ${tc.input}", tc.expectedNormalizedUrl, ready.normalizedUrl)
        }

        unsupportedUrls.forEach { bad ->
            val res = classifyClipLink(bad)
            assertTrue("Expected Unsupported for [$bad], got $res", res is ClipLinkStatus.Unsupported)
        }

        extractionCases.forEach { (raw, expected) ->
            assertEquals("extractShareUrl($raw)", expected, extractShareUrl(raw))
        }

        assertEquals(ClipLinkStatus.Empty, classifyClipLink("   "))
    }

    @Test
    fun `resolveInstagramShareRedirect follows relative IG redirects, caps hops, and blocks off-domain targets`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/share/hop1/") { ex ->
                ex.responseHeaders.add("Location", "/share/hop2/?utm_source=ig")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            createContext("/share/hop2/") { ex ->
                ex.responseHeaders.add("Location", "https://www.instagram.com/reel/FinalReel1/?igsh=strip")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            createContext("/share/evil/") { ex ->
                ex.responseHeaders.add("Location", "https://evil.example/reel/Phish1/")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            createContext("/share/loop/") { ex ->
                ex.responseHeaders.add("Location", "/share/loop/")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            start()
        }
        val port = server.address.port
        val localFactory: (String) -> HttpURLConnection = { rawUrl ->
            val u = URI(rawUrl)
            val local = URI("http", null, "127.0.0.1", port, u.rawPath, u.rawQuery, null).toURL()
            local.openConnection() as HttpURLConnection
        }
        try {
            assertEquals(
                "https://www.instagram.com/reel/FinalReel1/",
                resolveInstagramShareRedirect("https://www.instagram.com/share/hop1/", localFactory),
            )
            assertNull(resolveInstagramShareRedirect("https://www.instagram.com/share/evil/", localFactory))
            assertNull(resolveInstagramShareRedirect("https://www.instagram.com/share/loop/", localFactory))
        } finally {
            server.stop(0)
        }
    }
}
