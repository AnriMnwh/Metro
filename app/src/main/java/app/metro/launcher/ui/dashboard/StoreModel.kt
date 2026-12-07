package app.metro.launcher.ui.dashboard

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.EmuRelease
import app.metro.launcher.core.SourceFeed
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.emuUpdate
import app.metro.launcher.ui.dashboard.panes.FeedStatus
import app.metro.launcher.ui.dashboard.panes.ONLINE_TAIL_WIDTH
import app.metro.launcher.ui.theme.Metro

/**
 * One "Emulator updates" row. [item] is null for the closing Obtainium row, which opens [url]: Obtainium's refresh when it
 * is installed, its download page when it is not.
 */
internal data class EmuRow(
    val item: ContentItem?,
    val app: AppEntry?,
    val title: String,
    val line1: String?,
    val line2: String?,
    val url: String? = null,
)

/** A grid tile of a media section; [x]/[y] are pane-local, [column] is the entrance column. */
internal data class StoreTile(val item: ContentItem, val x: Dp, val y: Dp, val column: Int)

internal data class StoreEmuSection(val x: Dp, val column: Int, val rows: List<EmuRow>)

internal data class StoreGridSection(val title: String, val x: Dp, val column: Int, val tiles: List<StoreTile>)

/** The Refresh / Sources column; [emptyNote] is shown under it when no online section has anything to show. */
internal data class StoreTailSection(val x: Dp, val column: Int, val status: FeedStatus, val emptyNote: String?)

/**
 * The online part of the Store pane to the right of the Play Store block. A section whose sources are off or empty is
 * absent and the next one moves left, so [width] is always the real extent. With the feature off this is [EMPTY]
 * and the pane is exactly the Play Store block.
 */
internal data class StoreLayout(
    val emu: StoreEmuSection?,
    val newApps: StoreGridSection?,
    val itch: StoreGridSection?,
    val tail: StoreTailSection?,
    val width: Dp,
) {
    companion object {
        val EMPTY = StoreLayout(null, null, null, null, 0.dp)
    }
}

private const val GRID_ROWS = 3
private const val GRID_TILES = 6
private const val EMU_UPDATE_ROWS = 3

/** The Obtainium refresh deep link used by the closing emulator row when Obtainium is installed. */
internal const val OBTAINIUM_REFRESH_URL = "obtainium://refresh"

/** Obtainium's own site, opened by the closing emulator row when Obtainium is not installed. */
internal const val OBTAINIUM_SITE_URL = "https://obtainium.imranr.dev"

/** Obtainium's packages: the GitHub build and the F-Droid build. */
private val OBTAINIUM_PACKAGES = listOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")

/**
 * Lays the online sections out to the right of the existing block of [baseWidth] (0 when it is empty) whose last
 * entrance column is [baseColumn].
 *
 * [feeds] hold only enabled sources (as the repository promises) but [sources] is checked too, so a source switched off
 * a moment ago never shows stale rows. A feed whose last fetch failed keeps its previous items, and the tail reports the
 * failure. Emulator rows need the app in [installed] (by package) and its version name resolved in [versions] (an
 * absent key is still being resolved, so the row waits), skip releases that [emuUpdate] says are not newer, and keep at
 * most three before the Obtainium row ("Check in Obtainium", or "Get Obtainium" when [installed] lacks it). Merged
 * F-Droid/Izzy items are newest first. [online] false is the feature off: [StoreLayout.EMPTY].
 */
internal fun storeLayout(
    online: Boolean,
    baseWidth: Dp,
    baseColumn: Int,
    feeds: List<SourceFeed>,
    sources: List<ContentSource>,
    installed: Map<String, AppEntry>,
    versions: Map<String, String?>,
): StoreLayout {
    if (!online) return StoreLayout.EMPTY
    val d = Metro.Dimens
    val onSources = sources.filter { it.on }.associateBy { it.id }
    val live = feeds.filter { it.sourceId in onSources }
    fun itemsOf(vararg kinds: SourceKind): List<ContentItem> =
        live.filter { onSources.getValue(it.sourceId).kind in kinds }.flatMap { it.items }

    var x = if (baseWidth > 0.dp) baseWidth + d.SectionGap else 0.dp
    var column = if (baseWidth > 0.dp) baseColumn + 1 else 0

    // Emulator updates.
    val emuFeeds = live.filter { onSources.getValue(it.sourceId).kind == SourceKind.EMU_UPDATES }
    var emu: StoreEmuSection? = null
    // A failed fetch that never succeeded has nothing to show; one with earlier rows keeps them.
    if (emuFeeds.any { !it.failed || it.items.isNotEmpty() }) {
        val rows = ArrayList<EmuRow>()
        emuFeeds.flatMap { feed -> feed.items.map { feed to it } }
            .sortedByDescending { it.second.publishedMs }
            .forEach { (feed, item) ->
                val app = item.packageName?.let(installed::get) ?: return@forEach
                if (app.packageName !in versions) return@forEach
                val have = versions[app.packageName]
                if (!emuUpdate(have, app.lastUpdateTime, EmuRelease(item.subtitle, item.publishedMs, item.link))) return@forEach
                if (rows.size >= EMU_UPDATE_ROWS || rows.any { it.app?.packageName == app.packageName }) return@forEach
                rows += EmuRow(
                    item, app, app.label,
                    line1 = if (have.isNullOrBlank()) item.subtitle else "$have \u2192 ${item.subtitle}",
                    line2 = onSources.getValue(feed.sourceId).title,
                )
            }
        rows += if (OBTAINIUM_PACKAGES.any(installed::containsKey)) {
            EmuRow(null, null, "Check in Obtainium", null, null, OBTAINIUM_REFRESH_URL)
        } else {
            EmuRow(null, null, "Get Obtainium", "Keeps emulators up to date", null, OBTAINIUM_SITE_URL)
        }
        emu = StoreEmuSection(x, column, rows)
        x += d.StoreCategoriesWidth + d.SectionGap
        column++
    }

    fun grid(title: String, items: List<ContentItem>): StoreGridSection? {
        val shown = items.sortedByDescending { it.publishedMs }.distinctBy { it.packageName ?: it.id }.take(GRID_TILES)
        if (shown.isEmpty()) return null
        val section = StoreGridSection(
            title, x, column,
            shown.mapIndexed { i, item ->
                val col = i / GRID_ROWS
                StoreTile(item, x + (d.WideTileWidth + d.TileGap) * col, d.GridTop + d.Pitch * (i % GRID_ROWS), column + col)
            },
        )
        x += d.WideTileWidth * 2 + d.TileGap + d.SectionGap
        column += 2
        return section
    }

    val newApps = grid("New open-source apps", itemsOf(SourceKind.FDROID, SourceKind.IZZY))
    val itch = grid("itch.io \u00B7 Android", itemsOf(SourceKind.ITCH))

    val empty = emu == null && newApps == null && itch == null
    val tail = StoreTailSection(x, column, FeedStatus.of(live), if (empty) "No apps or updates yet." else null)
    return StoreLayout(emu, newApps, itch, tail, x + ONLINE_TAIL_WIDTH.dp)
}

internal fun storeItemMemoryKey(item: ContentItem): String = "store:${item.sourceId}:${item.id}"

internal const val STORE_REFRESH_KEY = "store:refresh"
internal const val STORE_SOURCES_KEY = "store:sources"
internal const val STORE_OBTAINIUM_KEY = "store:obtainium"
