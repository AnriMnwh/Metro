package app.metro.launcher.ui.dashboard.panes

import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.core.SourceKind

// Pure model of the online What's on sections (VIDEOS, NEWS, Refresh tail), plus the feed status and Refresh label the
// Store's online tail shares. Widths are design px at 1920x1080.

/** Videos: a 758 wide hero plus two 376 wide tiles (376 + 6 + 376 = 758). */
internal const val VIDEOS_WIDTH = 758

/** News: two columns of 372 wide tiles with the 6 px gap. */
internal const val NEWS_WIDTH = 750

/** The Refresh / Sources tail column: one wide tile, so a two-line status label fits. */
internal const val ONLINE_TAIL_WIDTH = 372

/** Gap between sections. */
internal const val ONLINE_SECTION_GAP = 60

internal const val MAX_VIDEOS = 3
internal const val MAX_NEWS = 6

internal data class OnlineBlocks(
    /** Newest first, at most [MAX_VIDEOS]: [0] is the 758x426 hero, the rest the two small tiles. */
    val videos: List<ContentItem>,
    /** Newest first, at most [MAX_NEWS], filled column-major into a 2x3 grid. */
    val news: List<ContentItem>,
    val sourceTitles: Map<String, String>,
    val status: FeedStatus,
)

/**
 * The online blocks, or null when the NEWS feature is off or no What's on source is switched on. With at least one
 * source on the Refresh tail always exists (even before any data), because the pane must be reachable to be able to
 * fetch anything. Items of a source that is off (or of the wrong kind for the section) are never shown.
 */
internal fun onlineBlocks(newsOn: Boolean, sources: List<ContentSource>, feeds: List<SourceFeed>): OnlineBlocks? {
    if (!newsOn) return null
    val active = sources.filter { it.on && (it.kind == SourceKind.YOUTUBE || it.kind == SourceKind.RSS) }
    if (active.isEmpty()) return null
    val byId = active.associateBy { it.id }
    val used = feeds.filter { it.sourceId in byId }
    fun pick(kind: SourceKind, max: Int): List<ContentItem> = used
        .filter { byId.getValue(it.sourceId).kind == kind }
        .flatMap { it.items }
        .distinctBy { it.sourceId to it.id }
        .sortedByDescending { it.publishedMs }
        .take(max)
    return OnlineBlocks(
        videos = pick(SourceKind.YOUTUBE, MAX_VIDEOS),
        news = pick(SourceKind.RSS, MAX_NEWS),
        sourceTitles = active.associate { it.id to it.title },
        status = FeedStatus.of(used),
    )
}

/** Pane-local x of each online section; [videosX] / [newsX] are null when that section collapses. */
internal data class OnlineLayout(val videosX: Int?, val newsX: Int?, val tailX: Int) {
    val end: Int get() = tailX + ONLINE_TAIL_WIDTH

    /** Neither section has an item: the tail shows a one-line note under its tiles. */
    val empty: Boolean get() = videosX == null && newsX == null
}

/** Sections left to right from [x0]; an empty section leaves no hole. */
internal fun onlineLayout(x0: Int, hasVideos: Boolean, hasNews: Boolean): OnlineLayout {
    var x = x0
    var videosX: Int? = null
    var newsX: Int? = null
    if (hasVideos) { videosX = x; x += VIDEOS_WIDTH + ONLINE_SECTION_GAP }
    if (hasNews) { newsX = x; x += NEWS_WIDTH + ONLINE_SECTION_GAP }
    return OnlineLayout(videosX, newsX, x)
}

/** "source · 3 h ago". */
internal fun onlineSubtitle(sourceTitle: String?, nowMs: Long, publishedMs: Long): String {
    val ago = if (publishedMs > 0) agoText(nowMs, publishedMs) else null
    return listOfNotNull(sourceTitle?.takeIf { it.isNotBlank() }, ago).joinToString(" · ")
}

/**
 * The shown feeds' state. [failed]: some source's last fetch failed. [fetchedMs]: when the shown data was fetched, so
 * for a failure the failed sources' last success (their items are still shown); 0 when there is none.
 */
internal data class FeedStatus(val fetchedMs: Long, val failed: Boolean) {
    companion object {
        fun of(feeds: List<SourceFeed>): FeedStatus {
            val failed = feeds.filter { it.failed }
            return FeedStatus(failed.ifEmpty { feeds }.maxOfOrNull { it.fetchedMs } ?: 0L, failed.isNotEmpty())
        }
    }
}

/**
 * The Refresh tile label of both online panes: "Updating…" while a fetch runs, "Couldn't update · updated 2 h ago"
 * (or "Couldn't update") after a failure, "Updated 2 h ago", or "Refresh" before the first fetch.
 */
internal fun refreshLabel(status: FeedStatus, updating: Boolean, nowMs: Long): String {
    if (updating) return "Updating\u2026"
    val ago = if (status.fetchedMs > 0) "updated " + agoText(nowMs, status.fetchedMs).lowercase() else null
    return when {
        status.failed -> listOfNotNull("Couldn't update", ago).joinToString(" \u00B7 ")
        ago == null -> "Refresh"
        else -> ago.replaceFirstChar(Char::uppercaseChar)
    }
}

internal fun onlineItemKey(item: ContentItem) = "whatson:${item.sourceId}:${item.id}"
internal const val REFRESH_KEY = "whatson:refresh"
internal const val SOURCES_KEY = "whatson:sources"

/** "Just now", "5 min ago", "3 h ago", "1 day ago", "2 days ago", "3 weeks ago". */
internal fun agoText(nowMs: Long, thenMs: Long): String {
    val minutes = ((nowMs - thenMs) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        minutes < 2 * 24 * 60 -> "1 day ago"
        minutes < 14 * 24 * 60 -> "${minutes / (24 * 60)} days ago"
        else -> "${minutes / (7 * 24 * 60)} weeks ago"
    }
}
