package app.metro.launcher

import android.util.Xml
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.SourceKind
import app.metro.launcher.data.content.newFeedParser
import app.metro.launcher.data.content.parseFeedBytes
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Catches: the platform's own pull parser expanding a DOCTYPE's entities (billion laughs) before the feed guard sees
 * them. JVM tests use kxml2, so only the device can prove both production parsers are refused.
 */
@RunWith(AndroidJUnit4::class)
class FeedParserDeviceTest {
    @Test
    fun billionLaughsIsRefusedByEveryPlatformParser() {
        val source = ContentSource("s", SourceKind.RSS, "Src", "https://example.com/feed")
        val laughs = buildString {
            append("<?xml version=\"1.0\"?>\n<!DOCTYPE rss [<!ENTITY l0 \"lol\">")
            for (i in 1..9) append("<!ENTITY l$i \"").append("&l${i - 1};".repeat(10)).append("\">")
            append("]>\n<rss><channel><item><title>&l9;</title><link>https://example.com/a</link></item></channel></rss>")
        }.toByteArray()
        assertNull(parseFeedBytes(laughs, source, Xml::newPullParser))
        assertNull(parseFeedBytes(laughs, source, ::newFeedParser))
    }
}
