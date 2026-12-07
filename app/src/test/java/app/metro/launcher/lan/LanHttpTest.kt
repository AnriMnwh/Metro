package app.metro.launcher.lan

import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.SourceKind
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.URLEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LanHttpTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUv"
    private val host = "192.168.1.20:41234"
    private val phone = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 77))

    private fun request(raw: String): LanHttp.Request =
        (LanHttp.parseRequest(raw.byteInputStream(Charsets.ISO_8859_1)) as LanHttp.Parsed.Ok).request

    private fun get(path: String, hostHeader: String = host) = request("GET $path HTTP/1.1\r\nHost: $hostHeader\r\n\r\n")

    private fun rejected(route: LanHttp.Route) = route is LanHttp.Route.Reject && route.response.status == 404

    /** Bug caught: the page is served to anyone who guesses or omits the token. */
    @Test fun wrongOrMissingTokenIsA404() {
        assertTrue(LanHttp.route(get("/$token/"), token, host, phone) is LanHttp.Route.ShowPage)
        assertTrue(rejected(LanHttp.route(get("/"), token, host, phone)))
        assertTrue(rejected(LanHttp.route(get("/${token.dropLast(1)}x/"), token, host, phone)))
        assertTrue(rejected(LanHttp.route(get("/$token"), token, host, phone)))
        assertTrue(rejected(LanHttp.route(get("/$token/x"), token, host, phone)))
        assertTrue(rejected(LanHttp.route(get("/$token/?a=1"), token, host, phone)))
    }

    /** Bug caught: a DNS-rebinding page (foreign Host) can read or submit, or a second Host header slips through. */
    @Test fun foreignOrDuplicateHostIsRefused() {
        assertTrue(rejected(LanHttp.route(get("/$token/", "evil.example:41234"), token, host, phone)))
        assertTrue(rejected(LanHttp.route(request("GET /$token/ HTTP/1.1\r\n\r\n"), token, host, phone)))
        val twoHosts = "GET /$token/ HTTP/1.1\r\nHost: $host\r\nHost: evil.example\r\n\r\n"
        assertSame(LanHttp.Parsed.Bad, LanHttp.parseRequest(twoHosts.byteInputStream()))
    }

    /** Bug caught: a public, loopback or IPv6 peer is served even with the right token. */
    @Test fun nonPrivatePeerIsRefused() {
        val peers = listOf("8.8.8.8", "127.0.0.1", "169.254.1.1", "172.32.0.1", "::1").map { InetAddress.getByName(it) }
        peers.forEach { assertTrue(it.hostAddress, rejected(LanHttp.route(get("/$token/"), token, host, it))) }
        listOf("10.0.0.2", "172.16.5.4", "192.168.0.9").map { InetAddress.getByName(it) }.forEach {
            assertTrue(it.hostAddress, LanHttp.route(get("/$token/"), token, host, it) is LanHttp.Route.ShowPage)
        }
    }

    /** Bug caught: an oversize body or header block is read into memory instead of refused unread. */
    @Test fun oversizeRequestIsRefusedWithoutReadingTheBody() {
        val head = "POST /$token/save HTTP/1.1\r\nHost: $host\r\nContent-Length: ${LanHttp.MAX_BODY_BYTES + 1}\r\n\r\n"
        val bodyNeverRead = object : InputStream() {
            private val headStream = ByteArrayInputStream(head.toByteArray())
            override fun read(): Int = headStream.read().also { if (it < 0) error("body was read") }
        }
        assertSame(LanHttp.Parsed.TooLarge, LanHttp.parseRequest(bodyNeverRead))
        val hugeHeader = "GET /$token/ HTTP/1.1\r\nX: ${"a".repeat(LanHttp.MAX_HEADER_BYTES)}\r\n\r\n"
        assertSame(LanHttp.Parsed.TooLarge, LanHttp.parseRequest(hugeHeader.byteInputStream()))
        val chunked = "POST /$token/save HTTP/1.1\r\nHost: $host\r\nTransfer-Encoding: chunked\r\n\r\n"
        assertSame(LanHttp.Parsed.Bad, LanHttp.parseRequest(chunked.byteInputStream()))
    }

    /** Bug caught: a save is accepted as a GET, or with a non-form body type. */
    @Test fun saveNeedsPostWithAFormBody() {
        val body = "key=abc"
        fun post(type: String) = request(
            "POST /$token/save HTTP/1.1\r\nHost: $host\r\nContent-Type: $type\r\nContent-Length: ${body.length}\r\n\r\n$body",
        )
        assertTrue(LanHttp.route(post("application/x-www-form-urlencoded"), token, host, phone) is LanHttp.Route.Save)
        assertTrue(rejected(LanHttp.route(post("text/plain"), token, host, phone)))
        assertTrue(rejected(LanHttp.route(get("/$token/save"), token, host, phone)))
    }

    private val existing = listOf(
        ContentSource("izzy", SourceKind.IZZY, "IzzyOnDroid", "https://apt.izzysoft.de/fdroid/repo", builtIn = true),
        ContentSource("u-1", SourceKind.RSS, "My blog", "https://blog.example/feed"),
    )

    private fun form(vararg pairs: Pair<String, String>) =
        LanHttp.parseForm(pairs.joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }.toByteArray())!!

    /** Bug caught: a save persists an invalid key, or a malformed key wipes the stored one. */
    @Test fun invalidKeyIsNeverStored() {
        val bad = LanHttp.submission(form("key" to "not a key!"), null) { "new" }
        assertSame(LanHttp.KeyChange.Keep, bad.key)
        assertFalse(bad.errors.isEmpty())
        val good = LanHttp.submission(form("key" to " 0123456789abcdefABCDEF "), null) { "new" }
        assertEquals("0123456789abcdefABCDEF", (good.key as LanHttp.KeyChange.Replace).key)
        assertTrue(good.errors.isEmpty())
        assertSame(LanHttp.KeyChange.Keep, LanHttp.submission(form("key" to ""), null) { "new" }.key)
    }

    /** Bug caught: an http:// feed is stored, removal or the on switch is lost, or a forged id adds a row. */
    @Test fun feedRowsAreValidatedAndApplied() {
        val sub = LanHttp.submission(
            form(
                "id0" to "izzy", "title0" to "IzzyOnDroid", "url0" to "https://apt.izzysoft.de/fdroid/repo", "kind0" to "IZZY",
                "id1" to "u-1", "title1" to "My blog", "url1" to "https://blog.example/feed", "kind1" to "RSS", "remove1" to "1",
                "id2" to "forged", "title2" to "X", "url2" to "https://x.example/", "kind2" to "RSS", "on2" to "1",
                "id3" to "", "title3" to "Videos", "url3" to "https://www.youtube.com/feeds/videos.xml?channel_id=abc",
                "kind3" to "YOUTUBE", "on3" to "1",
            ),
            existing,
        ) { "u-new" }
        assertTrue(sub.errors.isEmpty())
        assertEquals(
            listOf(
                existing[0].copy(on = false),
                ContentSource("u-new", SourceKind.YOUTUBE, "Videos", "https://www.youtube.com/feeds/videos.xml?channel_id=abc"),
            ),
            sub.sources,
        )

        val insecure = LanHttp.submission(
            form("id0" to "", "title0" to "Plain", "url0" to "http://blog.example/feed", "kind0" to "RSS", "on0" to "1"),
            existing,
        ) { "u-new" }
        assertFalse(insecure.errors.isEmpty())
    }

    /** Bug caught (L1): a POST without source rows (stale or truncated form) deletes every saved feed. */
    @Test fun postWithoutSourceRowsKeepsEverySource() {
        val sub = LanHttp.submission(form("key" to ""), existing) { "u-new" }
        assertTrue(sub.errors.isEmpty())
        // Null means "unchanged": nothing is written.
        assertEquals(null, sub.sources)
    }

    /** Bug caught: the stored key or a feed title is echoed unescaped into the page. */
    @Test fun pageNeverEchoesTheKeyAndEscapesTitles() {
        val html = LanPage.form(keySaved = true, sources = listOf(existing[1].copy(title = "<script>x</script>")), accentArgb = 0xFF0063B1.toInt())
        assertTrue(html.contains("Key saved: yes"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("plain HTTP"))
    }
}
