package app.metro.launcher.ui.collection

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import app.metro.launcher.ui.LocalUiMemory
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.core.UiSound
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.gate
import app.metro.launcher.core.featureOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.focusMemory
import app.metro.launcher.input.padInput
import app.metro.launcher.input.rememberFocusMemory
import app.metro.launcher.ui.dashboard.COLLECTION_TITLE
import app.metro.launcher.ui.components.AppTile
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.IconTile
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.SectionHeader
import app.metro.launcher.ui.components.contentOnAccent
import app.metro.launcher.ui.components.rememberAddRomFolder
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.ui.theme.marginStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Games & apps": a left rail (title, filters, sort, storage meter) and a 3-row horizontally scrolling grid.
 * B → [NavEvent.Back]; LT/RT page the grid by one viewport. Pass [active] = false while a flyout covers it, so its
 * focus memory does not pull focus out from under the flyout on resume or when touch mode ends.
 */
@OptIn(ExperimentalFoundationApi::class) // LazyLayoutCacheWindow
@Composable
fun CollectionScreen(onEvent: (NavEvent) -> Unit, modifier: Modifier = Modifier, active: Boolean = true) {
    val graph = LocalAppGraph.current
    val usage = graph.usage
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val hidden by graph.library.hidden.collectAsStateWithLifecycle(emptySet())
    val overrides by graph.library.gameOverrides.collectAsStateWithLifecycle(emptyMap())
    val recents by graph.library.recents.collectAsStateWithLifecycle(emptyList())
    val romsOn by remember(graph) { graph.settings.prefs.featureOn(Feature.ROMS) }.collectAsStateWithLifecycle(false)
    val roots by graph.roms.roots.collectAsStateWithLifecycle(emptyList())
    // All-time play time per stats id; a null snapshot (stats off or not loaded) hides the Most played sort.
    val statsFlow = remember(graph) {
        gate<StatsSnapshot?>(graph.settings.prefs.featureOn(Feature.PLAY_STATS), null) { graph.stats.snapshot }
    }
    val snapshot by statsFlow.collectAsStateWithLifecycle(initialValue = null)

    // Kept in the activity's UiMemory, so a DEEP rebuild returns to the same filter, sort, column and tile.
    val kept = LocalUiMemory.current.collection
    var filter by remember { mutableStateOf(kept.filter) }
    var requestedSort by remember { mutableStateOf(kept.sort) }
    var accessTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { accessTick++ }
    var hasUsage by remember { mutableStateOf(false) }
    LaunchedEffect(usage, accessTick) {
        hasUsage = withContext(Dispatchers.IO) { usage.hasAccess }
    }
    val sorts = remember(hasUsage, snapshot != null) {
        CollectionSort.entries.filter {
            (hasUsage || it != CollectionSort.SIZE) && (it != CollectionSort.MOST_PLAYED || snapshot != null)
        }
    }
    val sort = if (requestedSort in sorts) requestedSort else CollectionSort.NAME

    // Sizes load once, in the background, the first time the Size sort is chosen.
    var sizes by remember { mutableStateOf(kept.sizes) }
    LaunchedEffect(sort, apps) {
        if (sort != CollectionSort.SIZE) return@LaunchedEffect
        // A ROM's size comes from its document, so never ask the package manager for its empty package name.
        val missing = apps.filter { it.rom == null }.map { it.packageName }.distinct().filter { it !in sizes }
        if (missing.isEmpty()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            coroutineScope {
                val out = HashMap<String, Long>(missing.size)
                for (chunk in missing.chunked(4)) {
                    chunk.map { pkg -> async { pkg to usage.appSizeBytes(pkg) } }.awaitAll()
                        .forEach { (pkg, bytes) -> if (bytes != null) out[pkg] = bytes }
                }
                out
            }
        }
        sizes = sizes + loaded
    }
    val storage by produceState(null as app.metro.launcher.core.StorageInfo?, hasUsage) {
        value = if (hasUsage) usage.storage() else null
    }

    val playedMs = remember(snapshot) { snapshot?.totals?.mapValues { it.value.totalMs }.orEmpty() }
    val items = remember(apps, filter, sort, hidden, overrides, recents, sizes, playedMs) {
        CollectionModel.items(apps, filter, sort, hidden, overrides, recents, sizes, playedMs)
    }
    // Like the Activity pane's one-time "Allow screenshots" tile: the first Games/All tile adds the first ROM folder.
    val addFolder = rememberAddRomFolder()
    val showAddFolder = romsOn && roots.isEmpty() && (filter == CollectionFilter.GAMES || filter == CollectionFilter.ALL)
    val lead = if (showAddFolder) 1 else 0

    val memory = rememberFocusMemory(active)
    val railFocus = remember { FocusRequester() }
    val gridState = rememberLazyGridState(kept.firstItem, kept.firstItemOffset)
    val scope = rememberCoroutineScope()
    val slide = remember { PageSlide() }
    val itemsNow by rememberUpdatedState(items)
    val gapPx = with(LocalDensity.current) { Metro.Dimens.TileGap.roundToPx() }

    DisposableEffect(Unit) {
        onDispose {
            kept.filter = filter
            kept.sort = requestedSort
            kept.sizes = sizes
            kept.firstItem = gridState.firstVisibleItemIndex
            kept.firstItemOffset = gridState.firstVisibleItemScrollOffset
            kept.focusKey = memory.lastKey
        }
    }

    // A new filter or sort (or the size load that reorders it) starts at the first column; key-based scroll keeping
    // would otherwise leave a clipped column at the left edge. The first run is the kept (or initial) position.
    val scrollReset = remember { BooleanArray(1) }
    LaunchedEffect(filter, sort, sizes, lead) {
        if (scrollReset[0]) gridState.scrollToItem(0) else scrollReset[0] = true
    }

    // First focus goes to the first grid item, or the active rail filter when the grid is empty.
    val inputModes = LocalInputModeManager.current
    LaunchedEffect(Unit) {
        // Opened by a tap, the window is in touch mode and the platform refuses focus requests until the
        // ComposeView itself is focused; ask for keyboard mode first so the first D-pad press moves.
        inputModes.requestInputMode(InputMode.Keyboard)
        if (memory.lastKey == null) {
            val key = kept.focusKey?.takeIf { k -> itemsNow.any { it.key == k } }
                ?: itemsNow.firstOrNull()?.key
                ?: if (showAddFolder) AppKey(ADD_FOLDER_KEY) else null
            key?.let { memory.onFocused(it) }
        }
        withFrameNanos { }
        if (!memory.restore()) {
            FocusQuiet.hush()
            runCatching { railFocus.requestFocus() }
        }
    }

    fun page(direction: Int) {
        val list = itemsNow
        val total = lead + list.size
        if (total == 0) return
        val rows = Metro.Dimens.GridRows
        val viewport = gridState.layoutInfo.viewportSize.width
        val cell = gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.width ?: return
        val columns = maxOf(1, viewport / (cell + gapPx))
        // A press during a slide pages on from where that slide is going: the focused tile only moves when it ends.
        // The leading "Add games folder" tile shifts every list item one grid slot right.
        val from = when {
            slide.job?.isActive == true -> slide.target
            showAddFolder && memory.lastKey == AppKey(ADD_FOLDER_KEY) -> 0
            else -> {
                val idx = list.indexOfFirst { it.key == memory.lastKey }
                if (idx >= 0) idx + lead else 0
            }
        }
        val target = (from + direction * columns * rows).coerceIn(0, total - 1)
        // Slide by whole columns (clamped at the ends by the grid) rather than animateScrollToItem, whose first step
        // jumps toward an off-screen target and composes most of a page in one frame.
        val columnsToMove = target / rows - gridState.firstVisibleItemIndex / rows
        val dx = columnsToMove * (cell + gapPx) - gridState.firstVisibleItemScrollOffset
        slide.job?.cancel()
        slide.target = target
        slide.job = scope.launch {
            // Ease in-out, not the steep Standard curve: Standard moves ~1.4 columns in its first frame and composes and
            // places the next columns at once, which misses a 120 Hz vsync on the RP6. Ease-in spreads that over frames.
            gridState.animateScrollBy(dx.toFloat(), tween(Metro.Motion.PaneSlideMs, easing = FastOutSlowInEasing))
            val key = if (target < lead) AppKey(ADD_FOLDER_KEY) else list[target - lead].key
            memory.onFocused(key)
            memory.restore()
        }
    }

    val oled = LocalOled.current
    val safe = LocalSafeInsets.current
    val leftMargin = safe.marginStart(Metro.Dimens.LeftMargin)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(if (oled) Color.Black else Metro.Colors.CollectionPage)
            .padInput { action ->
                when (action) {
                    PadAction.BACK -> { graph.sounds.play(UiSound.BACK); onEvent(NavEvent.Back); true }
                    PadAction.LT -> { page(-1); true }
                    PadAction.RT -> { page(1); true }
                    else -> false
                }
            },
    ) {
        val compact = maxWidth < 1200.dp
        val railWidth = if (compact) 252.dp else Metro.Dimens.RailRowWidth
        val gridX = leftMargin + railWidth + if (compact) 36.dp else Metro.Dimens.CollectionGridX - Metro.Dimens.LeftMargin - Metro.Dimens.RailRowWidth
        BasicText(
            COLLECTION_TITLE,
            style = Metro.Type.CollectionTitle,
            softWrap = false,
            modifier = Modifier
                .offset(leftMargin, Metro.Dimens.CollectionTitleTop)
                .wrapContentWidth(Alignment.Start, unbounded = true),
        )
        Rail(
            filter = filter,
            onFilter = { filter = it },
            sort = sort,
            onSort = { requestedSort = sorts[(sorts.indexOf(sort) + 1) % sorts.size] },
            storage = storage,
            selectedFocus = railFocus,
            leftMargin = leftMargin,
            railWidth = railWidth,
            modifier = Modifier.fillMaxSize(),
        )
        SectionHeader(
            sort.label,
            Modifier.offset(gridX, Metro.Dimens.SectionHeaderTop),
        )
        if (items.isEmpty() && !showAddFolder) {
            BasicText(
                if (filter == CollectionFilter.HIDDEN) "No hidden apps" else "Nothing here",
                style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary),
                modifier = Modifier.offset(gridX, Metro.Dimens.GridTop),
            )
        }
        // The grid is inset by the focus-frame width so a focused tile's outside frame is not clipped. Padding, not
        // offset: an offset full-width grid ran 440 px past the screen edge, so its last columns counted as visible
        // and it neither scrolled to them nor paged by the real viewport.
        val frame = Metro.Dimens.FocusFrameOffset + Metro.Dimens.FocusFrame
        LazyHorizontalGrid(
            state = gridState,
            rows = GridCells.Fixed(Metro.Dimens.GridRows),
            modifier = Modifier
                .padding(start = gridX - frame, top = Metro.Dimens.GridTop - frame)
                .height(
                    Metro.Dimens.TileUnit * Metro.Dimens.GridRows +
                        Metro.Dimens.TileGap * (Metro.Dimens.GridRows - 1) + frame * 2,
                )
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = frame, top = frame, end = frame + safe.end, bottom = frame),
            horizontalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap),
            verticalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap),
            // Two columns either side of the viewport stay composed and measured (built in idle time, also while not
            // scrolling), so a D-pad step that scrolls the grid only places an existing column in its first frame.
            cacheWindow = LazyLayoutCacheWindow(
                ahead = (Metro.Dimens.TileUnit + Metro.Dimens.TileGap) * 2,
                behind = (Metro.Dimens.TileUnit + Metro.Dimens.TileGap) * 2,
                isNonScrollCachingEnabled = true,
            ),
        ) {
            if (showAddFolder) {
                item(key = ADD_FOLDER_KEY) {
                    IconTile(
                        MetroIcons.Download,
                        "Add games folder",
                        Modifier.size(Metro.Dimens.TileUnit).focusMemory(memory, AppKey(ADD_FOLDER_KEY)),
                        onClick = addFolder,
                    )
                }
            }
            items(items, key = { it.key.value }) { entry ->
                AppTile(
                    entry = entry,
                    modifier = Modifier
                        .size(Metro.Dimens.TileUnit)
                        .focusMemory(memory, entry.key),
                    onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(entry.key))) },
                )
            }
        }
    }
}

@Composable
private fun Rail(
    filter: CollectionFilter,
    onFilter: (CollectionFilter) -> Unit,
    sort: CollectionSort,
    onSort: () -> Unit,
    storage: app.metro.launcher.core.StorageInfo?,
    selectedFocus: FocusRequester,
    leftMargin: Dp,
    railWidth: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        Column(
            Modifier
                .offset(leftMargin, Metro.Dimens.GridTop)
                .width(railWidth),
            verticalArrangement = Arrangement.spacedBy(Metro.Dimens.RailPitch - Metro.Dimens.RailRowHeight),
        ) {
            CollectionFilter.entries.forEach { f ->
                val selected = f == filter
                RailItem(f.label, selected = selected, focusRequester = if (selected) selectedFocus else null) { onFilter(f) }
            }
            RailItem("Sort: ${sort.label}", selected = false, onClick = onSort)
        }
        if (storage != null) {
            StorageMeter(
                storage,
                Modifier
                    .offset(leftMargin, Metro.Dimens.StorageMeterTop)
                    .width(railWidth)
                    .height(Metro.Dimens.StorageMeterBottom - Metro.Dimens.StorageMeterTop),
            )
        }
    }
}

/** A 318×99 rail row: white-10 % fill (accent when it is the active filter), 24 Regular label, inside frame. */
@Composable
private fun RailItem(text: String, selected: Boolean, focusRequester: FocusRequester? = null, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val input = rememberMetroInput(onClick = onClick, focusRequester = focusRequester, frame = FrameStyle.Inside, pressScale = false)
    Box(
        Modifier
            .fillMaxWidth()
            .height(Metro.Dimens.RailRowHeight)
            .background(if (selected) accent else Metro.Colors.RowFill)
            .then(input),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(
            text,
            style = Metro.Type.MenuLabel.copy(color = if (selected) contentOnAccent(accent) else Metro.Colors.TextPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Metro.Dimens.MenuInset),
        )
    }
}

@Composable
private fun StorageMeter(info: app.metro.launcher.core.StorageInfo, modifier: Modifier = Modifier) {
    val used = (info.totalBytes - info.freeBytes).coerceAtLeast(0)
    val fraction = if (info.totalBytes > 0) (used.toFloat() / info.totalBytes).coerceIn(0f, 1f) else 0f
    Column(modifier, verticalArrangement = Arrangement.Bottom) {
        Box(Modifier.fillMaxWidth().height(8.dp).background(Metro.Colors.PivotInactive)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(LocalAccent.current))
        }
        Spacer(Modifier.height(12.dp))
        BasicText(
            "${gb(used)} used of ${gb(info.totalBytes)}",
            style = Metro.Type.ListSubLine,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun gb(bytes: Long): String = String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1_000_000_000.0)

private const val ADD_FOLDER_KEY = "rom:add-folder"

/** The LT/RT page slide in flight and the index it ends on. */
private class PageSlide {
    var job: Job? = null
    var target = 0
}

@Preview(widthDp = 1920, heightDp = 1080)
@Composable
private fun CollectionScreenPreview() {
    PreviewHost { CollectionScreen(onEvent = {}) }
}
