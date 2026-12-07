package app.metro.launcher.data.content

import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.OpenWith
import app.metro.launcher.core.SourceKind
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class FeedParserTest {

    private fun parse(xml: String, kind: SourceKind, title: String = "Src"): List<ContentItem> {
        val p = KXmlParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(StringReader(xml))
        return parseFeed(p, ContentSource("s", kind, title, "https://example.com/feed"))
    }

    /** Bug: YouTube or Atom entries come out with no link or no thumbnail (blank tiles that open nothing). */
    @Test
    fun youtubeAndAtomEntriesKeepTheirLinkAndThumbnail() {
        val yt = """<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
 <link rel="self" href="https://www.youtube.com/feeds/videos.xml?channel_id=UCx"/>
 <title>Retro Game Corps</title>
 <author><name>Retro Game Corps</name><uri>https://www.youtube.com/channel/UCx</uri></author>
 <entry>
  <id>yt:video:abc123</id>
  <yt:videoId>abc123</yt:videoId>
  <title>RP6 review</title>
  <link rel="alternate" href="https://www.youtube.com/watch?v=abc123"/>
  <published>2026-11-30T15:00:00+00:00</published>
  <updated>2026-12-01T10:00:00+00:00</updated>
  <media:group>
   <media:title>RP6 review</media:title>
   <media:content url="https://www.youtube.com/v/abc123?version=3" type="application/x-shockwave-flash" width="640" height="390"/>
   <media:thumbnail url="https://i2.ytimg.com/vi/abc123/hqdefault.jpg" width="480" height="360"/>
   <media:description>Watch &lt;img src="https://bad.example/x.jpg"&gt;</media:description>
  </media:group>
 </entry>
</feed>"""
        val v = parse(yt, SourceKind.YOUTUBE).single()
        assertEquals("https://www.youtube.com/watch?v=abc123", v.link)
        assertEquals("https://i2.ytimg.com/vi/abc123/hqdefault.jpg", v.imageUrl)
        assertEquals("yt:video:abc123", v.id)
        assertEquals("Retro Game Corps", v.subtitle)
        assertEquals(OpenWith.VIDEO_APP, v.open)
        assertEquals(1_796_050_800_000L, v.publishedMs) // published, not updated

        val atom = """<feed xmlns="http://www.w3.org/2005/Atom">
 <entry>
  <title type="html">Core update</title>
  <link rel="replies" href="https://blog.example/post#comments"/>
  <link href="https://blog.example/post"/>
  <link rel="enclosure" type="audio/mpeg" href="https://blog.example/a.mp3"/>
  <updated>2026-12-01T08:00:00Z</updated>
  <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>Hi</p><img src="//cdn.example/cover.png"/></div></content>
 </entry>
</feed>"""
        val a = parse(atom, SourceKind.RSS).single()
        assertEquals("https://blog.example/post", a.link)
        assertEquals("https://cdn.example/cover.png", a.imageUrl)
        assertEquals(1_796_112_000_000L, a.publishedMs)

        val itch = """<rss version="2.0"><channel><title>Latest games for Android - itch.io</title>
<item><guid>https://dev.itch.io/game</guid><title>Game [Free] [Android]</title><plainTitle>Game</plainTitle>
<imageurl>https://img.itch.zone/aW1n/315x250%23c/x.png</imageurl><price>${'$'}0.00</price>
<link>https://dev.itch.io/game</link><description><![CDATA[<img src="https://img.itch.zone/other.png"/>]]></description>
<pubDate>Wed, 02 Dec 2026 08:05:53 GMT</pubDate></item></channel></rss>"""
        val g = parse(itch, SourceKind.ITCH).single()
        assertEquals("Game", g.title)
        assertEquals("https://img.itch.zone/aW1n/315x250%23c/x.png", g.imageUrl)
        assertEquals("Free", g.subtitle)
        assertEquals(1_796_198_753_000L, g.publishedMs)
    }

    /** Bug: an undated item (publishedMs 0) sorts first, or a bad date crashes the whole feed. */
    @Test
    fun undatedItemsSortLast() {
        val rss = """<rss version="2.0"><channel>
<item><title>No date</title><link>https://n.example/0</link></item>
<item><title>Garbage date</title><link>https://n.example/g</link><pubDate>yesterday-ish</pubDate></item>
<item><title>Older</title><link>https://n.example/1</link><pubDate>Mon, 30 Nov 2026 10:00:00 +0000</pubDate></item>
<item><title>Newer</title><link>https://n.example/2</link><pubDate>Tue, 1 Dec 2026 10:00:00 EST</pubDate></item>
</channel></rss>"""
        val items = parse(rss, SourceKind.RSS)
        assertEquals(listOf("Newer", "Older"), items.take(2).map { it.title })
        assertEquals(setOf("No date", "Garbage date"), items.drop(2).map { it.title }.toSet())
        assertEquals(0L, items.last().publishedMs)
        assertEquals(1_796_137_200_000L, items[0].publishedMs) // EST = -05:00
    }

    /** Bug: HTML entities (double-escaped by WordPress) and markup are left in titles. */
    @Test
    fun titlesHaveEntitiesDecodedAndTagsStripped() {
        val rss = """<rss version="2.0"><channel>
<item><title>Retro&amp;#8217;s &lt;b&gt;best&lt;/b&gt; &amp;amp; more&amp;#x2026;</title><link>https://n.example/a</link></item>
<item><title><![CDATA[AYN &amp; Retroid&nbsp;news]]></title><link>https://n.example/b</link></item>
</channel></rss>"""
        val titles = parse(rss, SourceKind.RSS).map { it.title }
        assertEquals(listOf("Retro’s best & more…", "AYN & Retroid news"), titles)
    }

    /** Bug caught (M1): a DOCTYPE feed (billion laughs) is expanded instead of refused, exhausting memory. */
    @Test
    fun doctypeAndCustomEntitiesAreRefused() {
        val src = ContentSource("s", SourceKind.RSS, "Src", "https://example.com/feed")
        val laughs = """<?xml version="1.0"?>
<!DOCTYPE rss [<!ENTITY a "lol"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;"><!ENTITY c "&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;">]>
<rss><channel><item><title>&c;</title><link>https://example.com/a</link></item></channel></rss>"""
        assertNull(parseFeedBytes(laughs.toByteArray(), src, ::KXmlParser))
        val ok = """<rss><channel><item><title>A &amp; B &#38; C</title><link>https://example.com/a</link></item></channel></rss>"""
        assertEquals("A & B & C", parseFeedBytes(ok.toByteArray(), src, ::KXmlParser)?.single()?.title)
    }

    @Test
    fun htmlImgScannerIsLinearOnAdversarialInputAndValidatesVideoId() {
        val badHtml = "<img ".repeat(10_000)
        val t0 = System.nanoTime()
        assertNull(findHtmlImgSrc(badHtml))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms < 50)
        assertEquals("https://img.example/a.png", findHtmlImgSrc("<p><IMG alt='x' SRC=\"https://img.example/a.png\"></p>"))

        val yt = ContentSource("yt", SourceKind.YOUTUBE, "YT", "https://youtube.com/feeds/videos.xml")
        val feed = """<feed xmlns:yt="http://www.youtube.com/xml/schemas/2015"><entry>
            <title>Vid</title><link rel="alternate" href="https://youtube.com/watch?v=1"/>
            <yt:videoId>../evil?x=1</yt:videoId>
        </entry></feed>"""
        assertNull(parseFeedBytes(feed.toByteArray(), yt, ::KXmlParser)?.single()?.imageUrl)
    }
}
