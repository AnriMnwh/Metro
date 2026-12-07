package app.metro.launcher.data.content

import app.metro.launcher.core.SourceKind
import app.metro.launcher.data.net.Http
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceResolverTest {

    @Test
    fun normalizeDirectSource_handlesYoutubeIdsAndUrls() {
        val id = "UCoZQiN0o7f36H7PaW4fVhFw"
        val expected = "https://www.youtube.com/feeds/videos.xml?channel_id=$id"
        assertEquals(expected, SourceResolver.normalizeDirectSource(SourceKind.YOUTUBE, id))
        assertEquals(expected, SourceResolver.normalizeDirectSource(SourceKind.YOUTUBE, "https://youtube.com/channel/$id"))
        assertEquals(expected, SourceResolver.normalizeDirectSource(SourceKind.YOUTUBE, "youtube.com/channel/$id"))
        assertEquals(expected, SourceResolver.normalizeDirectSource(SourceKind.YOUTUBE, "https://m.youtube.com/channel/$id/videos"))
        assertEquals(expected, SourceResolver.normalizeDirectSource(SourceKind.YOUTUBE, expected))
        assertNull(SourceResolver.normalizeDirectSource(SourceKind.YOUTUBE, "@RetroGameCorps"))
    }

    @Test
    fun normalizeDirectSource_requiresHttpsForFeeds() {
        assertEquals("https://example.com/feed.xml", SourceResolver.normalizeDirectSource(SourceKind.RSS, "example.com/feed.xml"))
        assertEquals("https://example.com/feed.xml", SourceResolver.normalizeDirectSource(SourceKind.RSS, "https://example.com/feed.xml"))
        assertNull(SourceResolver.normalizeDirectSource(SourceKind.RSS, "http://example.com/feed.xml"))
    }

    @Test
    fun youtubePageUrl_acceptsValidHandlesAndYoutubeHostsOnly() {
        assertEquals("https://www.youtube.com/@RetroGameCorps", SourceResolver.youtubePageUrl("@RetroGameCorps"))
        assertEquals("https://www.youtube.com/@RetroGameCorps", SourceResolver.youtubePageUrl("https://youtube.com/@RetroGameCorps"))
        assertEquals("https://www.youtube.com/c/SomeChannel", SourceResolver.youtubePageUrl("https://m.youtube.com/c/SomeChannel"))
        assertNull(SourceResolver.youtubePageUrl("@"))
        assertNull(SourceResolver.youtubePageUrl("@foo/../redirect?q=bar"))
        assertNull(SourceResolver.youtubePageUrl("https://evil.example/@RetroGameCorps"))
        assertNull(SourceResolver.youtubePageUrl("http://youtube.com/@RetroGameCorps"))
    }

    @Test
    fun extractYoutubeChannel_parsesLinkOrExternalIdAndTitle() {
        val html = """
            <html><head>
            <title>Retro Game Corps &amp; Friends - YouTube</title>
            <link rel="alternate" type="application/rss+xml" href="https://www.youtube.com/feeds/videos.xml?channel_id=UCoZQiN0o7f36H7PaW4fVhFw">
            </head></html>
        """.trimIndent()
        assertEquals("UCoZQiN0o7f36H7PaW4fVhFw" to "Retro Game Corps & Friends", SourceResolver.extractYoutubeChannel(html))

        val jsonHtml = """{"externalId":"UCKF5151a6yAooOILrYTvfJg"}"""
        assertEquals("UCKF5151a6yAooOILrYTvfJg" to null, SourceResolver.extractYoutubeChannel(jsonHtml))
    }

    @Test
    fun resolve_handlesDirectSourcesAndRejectsInvalidHandlesWithoutNetwork() = runBlocking {
        val http = Http()
        val direct = SourceResolver.resolve(http, SourceKind.YOUTUBE, "", "UCoZQiN0o7f36H7PaW4fVhFw") { "u-1" }
        assertTrue(direct.isSuccess)
        assertEquals("https://www.youtube.com/feeds/videos.xml?channel_id=UCoZQiN0o7f36H7PaW4fVhFw", direct.getOrThrow().url)

        val badHandle = SourceResolver.resolve(http, SourceKind.YOUTUBE, "", "@foo/../bar") { "u-2" }
        assertTrue(badHandle.isFailure)

        val rss = SourceResolver.resolve(http, SourceKind.RSS, "Custom RSS", "example.com/rss.xml") { "u-3" }
        assertTrue(rss.isSuccess)
        assertEquals("Custom RSS", rss.getOrThrow().title)
        assertEquals("https://example.com/rss.xml", rss.getOrThrow().url)
    }

    @Test
    fun readPrefix_truncatesLargeHtmlPagesCleanly() {
        val head = "<html><head><title>Big Channel - YouTube</title><link rel=\"alternate\" href=\"https://www.youtube.com/feeds/videos.xml?channel_id=UCoZQiN0o7f36H7PaW4fVhFw\"></head>"
        val largeHtml = (head + "x".repeat(400_000) + "</html>").toByteArray()
        val prefix = Http.readPrefix(largeHtml.inputStream(), 256 * 1024, largeHtml.size.toLong())
        assertEquals(256 * 1024, prefix.size)
        assertEquals("UCoZQiN0o7f36H7PaW4fVhFw" to "Big Channel", SourceResolver.extractYoutubeChannel(prefix.decodeToString()))
    }
}
