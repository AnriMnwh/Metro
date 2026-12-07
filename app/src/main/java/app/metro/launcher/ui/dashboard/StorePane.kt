package app.metro.launcher.ui.dashboard

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.ContentItem
import app.metro.launcher.core.ContentRepository
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.StoreSlot
import app.metro.launcher.core.TileArt
import app.metro.launcher.ui.components.AppTile
import app.metro.launcher.ui.components.IconTile
import app.metro.launcher.ui.components.LocalPaneNear
import app.metro.launcher.ui.components.ListRow
import app.metro.launcher.ui.components.MediaTile
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.SectionHeader
import app.metro.launcher.ui.components.whileAtLeast
import app.metro.launcher.ui.components.contentOnAccent
import app.metro.launcher.ui.dashboard.panes.FeedStatus
import app.metro.launcher.ui.dashboard.panes.ONLINE_TAIL_WIDTH
import app.metro.launcher.ui.dashboard.panes.refreshLabel
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What the Store pane shows: the Play Store feature tile, categories, and user-picked store apps. */
internal data class StoreContent(
    val feature: Boolean,
    val playStore: AppEntry?,
    val categories: List<StoreSlot>,
    val customStores: List<AppEntry> = emptyList(),
) {
    val isEmpty: Boolean get() = !feature && categories.isEmpty() && customStores.isEmpty()

    val categoriesX: Dp get() = if (feature) Metro.Dimens.StoreCategoriesX else 0.dp

    val myStoresX: Dp
        get() = when {
            categories.isNotEmpty() -> categoriesX + Metro.Dimens.StoreCategoriesWidth + Metro.Dimens.SectionGap
            feature -> Metro.Dimens.StoreFeature + Metro.Dimens.SectionGap
            else -> 0.dp
        }

    val myStoresCols: Int get() = (customStores.size + Metro.Dimens.GridRows - 1) / Metro.Dimens.GridRows

    val myStoresBaseCol: Int get() = (if (feature) 3 else 0) + (if (categories.isNotEmpty()) 1 else 0)

    /** Last static entrance column index, or -1 if empty. */
    val lastColumn: Int
        get() = when {
            customStores.isNotEmpty() -> myStoresBaseCol + myStoresCols - 1
            categories.isNotEmpty() -> if (feature) 3 else 0
            feature -> 2
            else -> -1
        }

    /** Content extent: through My stores, Categories, or the feature tile alone. */
    val width: Dp
        get() = when {
            customStores.isNotEmpty() -> myStoresX + Metro.Dimens.Pitch * myStoresCols - Metro.Dimens.TileGap
            categories.isNotEmpty() -> categoriesX + Metro.Dimens.StoreCategoriesWidth
            feature -> Metro.Dimens.StoreFeature
            else -> 0.dp
        }

    val entryKey: Any
        get() = when {
            feature -> storeMemoryKey(StoreSlot.HOME)
            categories.isNotEmpty() -> storeMemoryKey(categories.first())
            else -> appMemoryKey(customStores.first().key)
        }

    companion object {
        /** Category rows in the 2015 order; slots that do not resolve on this device are left out. */
        private val ORDER = listOf(
            StoreSlot.GAMES, StoreSlot.MOVIES_TV, StoreSlot.MUSIC, StoreSlot.APPS, StoreSlot.SEARCH, StoreSlot.REDEEM,
        )

        fun of(slots: List<StoreSlot>, playStore: AppEntry?, customStores: List<AppEntry> = emptyList()) =
            StoreContent(StoreSlot.HOME in slots, playStore, ORDER.filter { it in slots }, customStores)
    }
}

/**
 * Store: a 642x642 "Play Store" feature tile, then "CATEGORIES" at x=684 as 102-high rows, each an accent square
 * with a 48 icon and a label, then the online sections of [layout]. [layout] is read only inside the online part, so a
 * feed publish recomposes that part alone. Coordinates are pane-local design px.
 */
@Composable
internal fun StorePane(
    content: StoreContent,
    layout: State<StoreLayout>,
    online: Boolean,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
    onOpen: (StoreSlot) -> Unit,
    modifier: Modifier,
) {
    val d = Metro.Dimens
    var focused by remember { mutableStateOf(false) }
    val gate = if (online) remember { FeedGate() } else null
    // The network gate: the only call site of open/refresh(STORE). Runs only while resumed with focus in this pane, or
    // to carry out a Refresh press.
    if (gate != null) FeedGateEffect(gate, ContentArea.STORE, active = focused || gate.pending)
    Box(modifier.onFocusChanged { focused = it.hasFocus }) {
        if (content.feature) {
            val featureModifier =
                Modifier.paneItem(host, storeMemoryKey(StoreSlot.HOME), 0.dp, d.GridTop, d.StoreFeature, d.StoreFeature)
            val store = content.playStore
            if (store != null) {
                AppTile(
                    store, featureModifier, hero = true, label = PLAY_STORE_TITLE,
                    onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(store.key))) },
                )
            } else {
                IconTile(MetroIcons.Store, PLAY_STORE_TITLE, featureModifier) { onOpen(StoreSlot.HOME) }
            }
        }
        if (content.categories.isNotEmpty()) {
            val x = content.categoriesX
            val column = if (content.feature) 3 else 0
            SectionHeader("Categories", Modifier.panePlace(host, x, d.SectionHeaderTop, column))
            content.categories.forEachIndexed { i, slot ->
                ListRow(
                    Modifier.paneItem(
                        host, storeMemoryKey(slot),
                        x, d.GridTop + (d.ListRowShort + d.TileGap) * i, d.StoreCategoriesWidth, d.ListRowShort, column,
                    ),
                    title = storeTitle(slot),
                    onClick = { onOpen(slot) },
                ) { CategorySquare(storeIcon(slot)) }
            }
        }
        if (content.customStores.isNotEmpty()) {
            val baseCol = content.myStoresBaseCol
            val rows = d.GridRows
            SectionHeader("My stores", Modifier.panePlace(host, content.myStoresX, d.SectionHeaderTop, baseCol))
            content.customStores.forEachIndexed { i, entry ->
                val col = i / rows
                val row = i % rows
                AppTile(
                    entry,
                    Modifier.paneItem(
                        host, appMemoryKey(entry.key),
                        content.myStoresX + d.Pitch * col, d.GridTop + d.Pitch * row, d.TileUnit, d.TileUnit, baseCol + col,
                    ),
                    onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(entry.key))) },
                )
            }
        }
        if (gate != null) StoreOnlineSections(layout, gate, host, onEvent)
    }
}

/** Emulator updates, the two app grids and the Refresh / Sources tail; the only reader of [layout]. */
@Composable
private fun StoreOnlineSections(layout: State<StoreLayout>, gate: FeedGate, host: PaneHost, onEvent: (NavEvent) -> Unit) {
    val d = Metro.Dimens
    val graph = LocalAppGraph.current
    val l = layout.value
    l.emu?.let { section ->
        SectionHeader("Emulator updates", Modifier.panePlace(host, section.x, d.SectionHeaderTop, section.column))
        section.rows.forEachIndexed { i, row ->
            val key = row.item?.let(::storeItemMemoryKey) ?: STORE_OBTAINIUM_KEY
            ListRow(
                Modifier.paneItem(
                    host, key, section.x, d.GridTop + (d.ListRowTall + d.TileGap) * i,
                    d.StoreCategoriesWidth, d.ListRowTall, section.column,
                ),
                title = row.title, line1 = row.line1, line2 = row.line2,
                onClick = {
                    if (row.item != null) graph.links.open(row.item) else row.url?.let(graph.links::openUrl)
                },
            ) {
                val app = row.app
                if (app != null) EmuIcon(app) else CategorySquare(MetroIcons.Download, d.ListRowTall)
            }
        }
    }
    listOfNotNull(l.newApps, l.itch).forEach { section ->
        SectionHeader(section.title, Modifier.panePlace(host, section.x, d.SectionHeaderTop, section.column))
        section.tiles.forEach { tile ->
            StoreMedia(
                tile.item,
                Modifier.paneItem(host, storeItemMemoryKey(tile.item), tile.x, tile.y, d.WideTileWidth, d.TileUnit, tile.column),
            )
        }
    }
    l.tail?.let { tail ->
        OnlineTail(
            gate, tail.status, tail.emptyNote, host, tail.x, tail.column, STORE_REFRESH_KEY, STORE_SOURCES_KEY, onEvent,
        )
    }
}

/**
 * The online tail of the Store and What's on: a Refresh tile whose label carries the feed state, a Sources tile that
 * opens the online settings page, and [emptyNote] under them when the pane has no online items. Pane-local [x].
 */
@Composable
internal fun OnlineTail(
    gate: FeedGate,
    status: FeedStatus,
    emptyNote: String?,
    host: PaneHost,
    x: Dp,
    column: Int,
    refreshKey: Any,
    sourcesKey: Any,
    onEvent: (NavEvent) -> Unit,
) {
    val d = Metro.Dimens
    val width = ONLINE_TAIL_WIDTH.dp
    val updating = gate.updating
    // Time is read when the state changes only: the label never ticks on a timer.
    val now = remember(status, updating) { System.currentTimeMillis() }
    IconTile(
        MetroIcons.Refresh, refreshLabel(status, updating, now),
        Modifier.paneItem(host, refreshKey, x, d.GridTop, width, d.TileUnit, column),
    ) { gate.requestRefresh() }
    IconTile(
        MetroIcons.Globe, "Sources",
        Modifier.paneItem(host, sourcesKey, x, d.GridTop + d.Pitch, width, d.TileUnit, column),
    ) { onEvent(NavEvent.Open(Overlay.OnlineSettings)) }
    if (emptyNote != null) {
        BasicText(
            emptyNote,
            Modifier.panePlace(host, x, d.GridTop + d.Pitch * 2, column).width(width),
            style = Metro.Type.ListSubLine, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The network gate of an online pane. [FeedGateEffect] opens the area (cache, then stale sources) once focus has
 * settled in the pane; a Refresh press only bumps a counter that the same lifecycle-gated effect consumes, so no fetch
 * outlives RESUMED. A press is consumed when its refresh ends, finished or cancelled: one cut off by a pause is dropped,
 * never replayed as a forced refresh at the next resume. [updating] is true while a refresh runs, or an open that takes
 * long enough to be visible.
 */
@Stable
internal class FeedGate {
    private var requested by mutableIntStateOf(0)
    private var handled by mutableIntStateOf(0)

    var updating by mutableStateOf(false)
        private set

    /** A Refresh press not carried out yet (pressed by touch, without focus in the pane). */
    val pending: Boolean get() = requested != handled

    fun requestRefresh() {
        requested++
    }

    suspend fun run(lifecycle: Lifecycle, content: ContentRepository, area: ContentArea) {
        lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
            // An LB/RB pass through the pane starts no fetch; a pending Refresh press needs no settling.
            if (!pending) delay(OPEN_SETTLE_MS)
            snapshotFlow { requested }.collectLatest { tick ->
                val refresh = tick != handled
                coroutineScope {
                    val shown = launch {
                        if (!refresh) delay(UPDATING_SHOW_MS)
                        updating = true
                    }
                    try {
                        if (refresh) content.refresh(area) else content.open(area)
                    } finally {
                        // Also on cancellation: a refresh stopped by a pause (or by the next press) is not replayed.
                        handled = tick
                        shown.cancel()
                        updating = false
                    }
                }
            }
        }
    }
}

/** Runs [gate] while [active] (focus in the pane, or a pending Refresh) and the activity is RESUMED. */
@Composable
internal fun FeedGateEffect(gate: FeedGate, area: ContentArea, active: Boolean) {
    val graph = LocalAppGraph.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(gate, active, graph, lifecycle) {
        if (active) gate.run(lifecycle, graph.content, area)
    }
}

/**
 * A feed tile's image at [widthPx] x [heightPx]: loaded while RESUMED (a load may use the network), kept while paused,
 * and dropped when the lifecycle goes below STARTED, so a launcher kept warm behind a game holds no feed bitmaps.
 */
@Composable
internal fun rememberFeedImage(url: String?, widthPx: Int, heightPx: Int): State<ImageBitmap?> {
    val graph = LocalAppGraph.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<ImageBitmap?>(null, url, widthPx, heightPx, lifecycle) {
        if (url == null) return@produceState
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            try {
                lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
                    if (value == null) value = graph.images.load(url, widthPx, heightPx)
                }
            } finally {
                value = null
            }
        }
    }
}

/** Focus must rest in an online pane this long before its feeds are opened. */
private const val OPEN_SETTLE_MS = 400L

/** An open that finishes sooner (a memory or disk hit) never flashes "Updating…". */
private const val UPDATING_SHOW_MS = 150L

@Composable
private fun StoreMedia(item: ContentItem, modifier: Modifier) {
    val graph = LocalAppGraph.current
    val density = LocalDensity.current
    val w = with(density) { Metro.Dimens.WideTileWidth.roundToPx() }
    val h = with(density) { Metro.Dimens.TileUnit.roundToPx() }
    val image by rememberFeedImage(item.imageUrl, w, h)
    MediaTile(modifier, image, item.title, item.subtitle, onClick = { graph.links.open(item) })
}

/** The installed emulator's own art, square, in an emulator-update row. */
@Composable
private fun EmuIcon(entry: AppEntry) {
    val graph = LocalAppGraph.current
    val near = LocalPaneNear.current
    val side = with(LocalDensity.current) { Metro.Dimens.ListRowTall.roundToPx() }
    val art by produceState<TileArt?>(null, entry.key, entry.lastUpdateTime, side, near) {
        if (!near) return@produceState
        value = try {
            graph.art.load(entry.key, side, side)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    val a = art
    Box(Modifier.fillMaxSize().background(a?.backgroundColor ?: Color.Transparent)) {
        if (a != null) {
            a.background?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Image(a.foreground, null, contentScale = ContentScale.None, alignment = Alignment.Center, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun CategorySquare(icon: ImageVector, side: androidx.compose.ui.unit.Dp = Metro.Dimens.ListRowShort) {
    val accent = LocalAccent.current
    Box(Modifier.size(side).background(accent), contentAlignment = Alignment.Center) {
        Image(
            imageVector = icon,
            contentDescription = null,
            colorFilter = ColorFilter.tint(contentOnAccent(accent)),
            modifier = Modifier.size(Metro.Dimens.CategoryIcon),
        )
    }
}

private fun storeTitle(slot: StoreSlot): String = when (slot) {
    StoreSlot.HOME -> PLAY_STORE_TITLE
    StoreSlot.GAMES -> "Games"
    StoreSlot.APPS -> "Apps"
    StoreSlot.MOVIES_TV -> "Movies & TV"
    StoreSlot.MUSIC -> "Music"
    StoreSlot.REDEEM -> "Redeem a code"
    StoreSlot.SEARCH -> "Search"
}

private fun storeIcon(slot: StoreSlot): ImageVector = when (slot) {
    StoreSlot.HOME -> MetroIcons.Store
    StoreSlot.GAMES -> MetroIcons.Gamepad
    StoreSlot.APPS -> MetroIcons.Grid
    StoreSlot.MOVIES_TV -> MetroIcons.Film
    StoreSlot.MUSIC -> MetroIcons.Music
    StoreSlot.REDEEM -> MetroIcons.Gift
    StoreSlot.SEARCH -> MetroIcons.Search
}

private const val PLAY_STORE_TITLE = "Play Store"

/** Package of the Play Store, whose launcher entry supplies the feature tile's art. */
internal const val PLAY_STORE_PACKAGE = "com.android.vending"
