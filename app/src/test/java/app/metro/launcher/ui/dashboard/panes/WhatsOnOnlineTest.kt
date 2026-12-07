package app.metro.launcher.ui.dashboard.panes

import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.OpenWith
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.core.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhatsOnOnlineTest {
    private val yt = ContentSource("yt", SourceKind.YOUTUBE, "Retro Game Corps", "https://youtube.com/feed")
    private val rss = ContentSource("rss", SourceKind.RSS, "Retro Dodo", "https://retrododo.com/rss/")

    private fun item(source: String, id: String, at: Long) =
        ContentItem(id, source, id, "", null, "https://x/$id", at, OpenWith.CUSTOM_TAB)

    private fun feed(source: String, vararg items: ContentItem, fetched: Long = 1000L) =
        SourceFeed(source, fetched, items.toList())

    // Bug: a source switched off (or NEWS off) still shows its section or keeps the pane alive.
    @Test fun offSourceOrFeatureShowsNothing() {
        val feeds = listOf(feed("yt", item("yt", "a", 5)), feed("rss", item("rss", "b", 5)))
        assertNull(onlineBlocks(false, listOf(yt, rss), feeds))
        assertNull(onlineBlocks(true, listOf(yt.copy(on = false), rss.copy(on = false)), feeds))
        val b = onlineBlocks(true, listOf(yt, rss.copy(on = false)), feeds)!!
        assertEquals(listOf("a"), b.videos.map { it.id })
        assertEquals(emptyList<ContentItem>(), b.news)
    }

    // Bug: an empty section leaves a 750 px hole; the tail or next section does not move left.
    @Test fun emptySectionCollapses() {
        assertEquals(OnlineLayout(0, 818, 1628), onlineLayout(0, hasVideos = true, hasNews = true))
        assertEquals(OnlineLayout(null, 0, 810), onlineLayout(0, hasVideos = false, hasNews = true))
        assertEquals(OnlineLayout(100, null, 918), onlineLayout(100, hasVideos = true, hasNews = false))
        assertEquals(OnlineLayout(null, null, 0), onlineLayout(0, hasVideos = false, hasNews = false))
    }

    // Bug: the pane is unreachable before the first fetch, so nothing can ever be fetched (Refresh tail must exist
    // as soon as a source is on, even with no items).
    @Test fun refreshTailExistsBeforeAnyData() {
        val b = onlineBlocks(true, listOf(yt), emptyList())!!
        assertEquals(emptyList<ContentItem>(), b.videos)
        assertEquals(0L, b.status.fetchedMs)
    }

}
