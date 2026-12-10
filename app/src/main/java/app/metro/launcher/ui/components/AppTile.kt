package app.metro.launcher.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.ArtShape
import app.metro.launcher.core.EnsureResult
import app.metro.launcher.core.GameArt
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.TileArt
import app.metro.launcher.core.UiSound
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.statsId
import app.metro.launcher.unified.LiveAppTileData
import app.metro.launcher.unified.LocalUnifiedBridge
import app.metro.launcher.unified.HandheldLiveAppTileContent
import app.metro.launcher.data.art.ART_RETRY_MS
import app.metro.launcher.data.art.artShapeFor
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.resolveTileContentColor
import app.metro.launcher.ui.collection.isGame
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.Metro
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import androidx.compose.runtime.snapshotFlow

/**
 * Counts composed [AppTile]s still showing their placeholder. The activity holds the first frame of a rebuilt
 * composition (DEEP return) until this reaches 0, so tiles never draw grey and then pop in their art.
 */
class ArtTracker {
    var pending = 0
        private set

    internal fun add() { pending++ }
    internal fun remove() { pending-- }
}

val LocalArtTracker = staticCompositionLocalOf { ArtTracker() }

/**
 * A tile showing an app's [TileArt], always opaque. A / tap zooms the tile to full screen through [LocalLaunchZoom]
 * (which then launches the app); Start / long-press → [onMenu]. [hero] draws [label] in the text-hugging caption box
 * instead of the small tile label.
 *
 * Game art (feature on, key set, the app counts as a game, see [GameArtGate]): while Metro is resumed and the tile is
 * on screen, the tile asks [app.metro.launcher.core.GameArt.ensure] to fetch its art, and reloads when the art
 * changes. The first load never waits for that: [ArtTracker] only counts the disk-only
 * [app.metro.launcher.core.TileArtLoader.load].
 */
@Composable
fun AppTile(
    entry: AppEntry,
    modifier: Modifier,
    hero: Boolean = false,
    onMenu: () -> Unit,
    focusRequester: FocusRequester? = null,
    label: String = entry.label,
    liveData: LiveAppTileData? = null,
) {
    val graph = LocalAppGraph.current
    val zoom = LocalLaunchZoom.current
    val bridge = LocalUnifiedBridge.current
    val context = LocalContext.current
    val placed = remember { PlacedRef() }
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    val gate = LocalGameArtGate.current ?: remember(graph) { gameArtGate(graph) }
    DisposableEffect(gate) {
        gate.acquire()
        onDispose { gate.release() }
    }
    // Bumped when this app's game art changes; the reload keeps showing the old art until the new one is ready.
    var artVersion by remember { mutableIntStateOf(0) }
    // Bumped once this app's art is forgotten (marked as an app), after the files are gone. Derived, so a tile
    // recomposes only for its own key.
    val forgotten by remember(gate, entry.key) { derivedStateOf { gate.forgotten[entry.key] ?: 0 } }
    val near = LocalPaneNear.current
    // Tagged with its key so a slot reused for another app never shows the previous app's art. A ROM's tile also
    // reloads when its emulator changes, because that emulator's icon stands in for missing game art.
    val loaded by produceState<Pair<AppKey, TileArt>?>(
        null, entry.key, entry.lastUpdateTime, entry.rom?.emulatorPackage, sizePx, artVersion, forgotten, near,
    ) {
        if (!near || sizePx.width <= 0 || sizePx.height <= 0) return@produceState
        try {
            value = entry.key to graph.art.load(entry.key, sizePx.width, sizePx.height)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Uninstalled mid-load or undecodable icon: keep the placeholder fill.
        }
    }
    val current = loaded?.takeIf { it.first == entry.key }?.second
    val tracker = LocalArtTracker.current
    val waiting = near && current == null
    DisposableEffect(tracker, waiting) {
        if (waiting) tracker.add()
        onDispose { if (waiting) tracker.remove() }
    }
    val shape = if (sizePx.width > 0 && sizePx.height > 0) artShapeFor(sizePx.width, sizePx.height) else null
    val strip = LocalStripScroll.current
    // Recomposes this tile only when its own answer flips, not on every override change.
    val artWanted by remember(gate, entry) { derivedStateOf { gate.overrides.value?.let { isGame(entry, it) } == true } }
    var hadArtWanted by remember { mutableStateOf(false) }
    LaunchedEffect(artWanted) {
        if (hadArtWanted && !artWanted) artVersion++
        hadArtWanted = artWanted
    }
    if (artWanted && shape != null) GameArtEffect(entry, shape, placed, strip, reload = { artVersion++ })
    val placeholder = artPlaceholder()
    var liveBackVisible by remember(entry.key) { mutableStateOf(false) }
    val runProtected: (action: () -> Unit) -> Unit = { action ->
        val pg = bridge?.phoneGraph
        val isLocked = pg != null && (
            entry.key in pg.lockedAppKeys.value ||
                (entry.packageName.isNotEmpty() && entry.packageName in pg.lockedPackages.value)
            )
        val act = context as? android.app.Activity
        if (isLocked && pg != null && act != null) {
            pg.biometrics.authenticate(act, "Unlock $label", onSuccess = action)
        } else {
            action()
        }
    }
    MetroTileImpl(
        modifier = modifier
            .onSizeChanged { sizePx = it }
            .onPlaced { placed.place(it, strip?.value ?: 0) },
        label = if (hero || liveBackVisible) null else label,
        onClick = { runProtected { zoom.launch(entry.key, placed.bounds(), current?.backgroundColor ?: placeholder) } },
        onMenu = { runProtected(onMenu) },
        focusRequester = focusRequester,
        // Under a full-bleed layer (banner, adaptive background) the colour only feeds the label contrast check.
        background = current?.backgroundColor ?: placeholder,
        seeThrough = false,
        clickSound = UiSound.LAUNCH,
        // Full-bleed banner/game art is busy right where the label sits; a plain icon tile keeps its flat band.
        labelScrim = !liveBackVisible && current?.banner != null,
    ) {
        HandheldLiveAppTileContent(
            label = label,
            statsId = entry.statsId,
            isHero = hero,
            liveData = liveData,
            onBackVisibleChanged = { liveBackVisible = it },
        ) {
            if (current != null) TileArtContent(current)
            if (hero) HeroCaption(label)
        }
    }
}

/** Fill of an art tile while its art loads: #1E1E1E, or black in OLED mode. */
@Composable
internal fun artPlaceholder(): Color = if (LocalOled.current) Metro.Colors.Background else Metro.Colors.ArtPlaceholder

@Composable
private fun TileArtContent(art: TileArt) {
    val banner = art.banner
    if (banner != null) {
        // The app's own wide artwork (TV-style banner), pre-cropped to the tile: it replaces the icon.
        Image(bitmap = banner, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        return
    }
    val bg = art.background
    if (bg != null) {
        // Adaptive icon: background layer, rendered at the tile's size.
        Image(bitmap = bg, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
    // The loader renders the foreground tile-sized and already placed (above the label, or centred on wide tiles).
    Image(
        bitmap = art.foreground,
        contentDescription = null,
        contentScale = ContentScale.None,
        alignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
    )
}

/** The hero caption: a contrasting 60 % box, 80 high, hugging the 42 Light title at the bottom-left. */
@Composable
internal fun BoxScope.HeroCaption(label: String) {
    val textMode = LocalTileTextColor.current
    val captionBg = if (textMode == TileTextColor.BLACK) Color(0xCCFFFFFF) else Metro.Colors.CaptionBox
    val captionFg = resolveTileContentColor(textMode, Metro.Colors.TextPrimary)
    Box(
        Modifier
            .align(Alignment.BottomStart)
            .wrapContentWidth(Alignment.Start)
            .height(Metro.Dimens.HeroCaptionHeight)
            .background(captionBg)
            .padding(horizontal = Metro.Dimens.HeroCaptionInset),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(
            text = label,
            style = Metro.Type.HeroCaption.copy(color = captionFg),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Delay before a tile that came on screen asks for its game art. */
private const val ENSURE_SETTLE_MS = 300L

/**
 * The dashboard strip's scroll, which the strip applies as a layer translation (no re-placement), or null outside
 * the dashboard, where scrolling re-places the tile.
 */
val LocalStripScroll = staticCompositionLocalOf<ScrollState?> { null }

/** True when the tile is on the active pane or an immediate neighbour (false defers off-screen cold-start decodes). */
val LocalPaneNear = staticCompositionLocalOf { true }

/** Holds the tile's coordinates without state reads, so moving the tile never recomposes it. */
private class PlacedRef {
    var coordinates: LayoutCoordinates? = null
        private set

    /** Left edge in strip coordinates (root x at scroll 0), width, root width, and whether the rows are on screen. */
    private var stripX = 0f
    private var width = 0
    private var rootWidth = 0
    private var rowsOnScreen = false

    /** Bumped on every placement, so the visibility flow re-evaluates. */
    private val placements = MutableStateFlow(0L)

    /** [scroll] is the strip's scroll value at this placement (0 outside the dashboard). */
    fun place(c: LayoutCoordinates, scroll: Int) {
        coordinates = c
        val root = c.findRootCoordinates().size
        val p = c.positionInRoot()
        stripX = p.x + scroll
        width = c.size.width
        rootWidth = root.width
        rowsOnScreen = p.y < root.height && p.y + c.size.height > 0
        placements.value++
    }

    private fun visibleAt(scroll: Int): Boolean =
        rowsOnScreen && stripX - scroll < rootWidth && stripX + width - scroll > 0

    /**
     * Whether any part of the tile is in the window. On the dashboard it follows [strip]'s scroll through
     * [snapshotFlow]; collect it only while it is needed, since that observes every scrolled frame.
     */
    fun onScreen(strip: ScrollState?): Flow<Boolean> =
        if (strip == null) {
            placements.map { visibleAt(0) }
        } else {
            combine(snapshotFlow { strip.value }, placements) { s, _ -> visibleAt(s) }
        }.distinctUntilChanged()

    fun bounds(): Rect = coordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}

/**
 * Asks for this game's art while Metro is resumed and the tile is on screen, and reloads the tile when the art
 * changes. Composed only while [GameArtGate] wants art and the app counts as a game; leaving composition (Game art
 * off, key removed, marked as an app) reloads the tile once so downloaded art it holds goes away. A tile that never
 * wanted art never composes this, so the first frame pays no redundant reload.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun GameArtEffect(entry: AppEntry, shape: ArtShape, placed: PlacedRef, strip: ScrollState?, reload: () -> Unit) {
    val graph = LocalAppGraph.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentReload by rememberUpdatedState(reload)
    LaunchedEffect(entry, shape) {
        // Never in a game: Metro is paused there, and leaving RESUMED cancels any fetch in flight.
        lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
            val gameArt = graph.gameArt
            launch { gameArt.changed.collect { if (it == entry.key) currentReload() } }
            if (withContext(Dispatchers.IO) { gameArt.cached(entry.key, shape) } != null) return@whileAtLeast
            while (true) {
                // Only from here is the strip's scroll observed, until ensure answers.
                val result = placed.onScreen(strip)
                    .mapLatest { seen ->
                        if (!seen) return@mapLatest null
                        // Tiles only scrolled past are cancelled before they queue a request.
                        delay(ENSURE_SETTLE_MS)
                        gameArt.ensure(entry, shape)
                    }
                    .first { it != null }
                if (result != EnsureResult.LATER) break
                // Offline or metered: stop watching the scroll; ask again after the retry delay or on the next resume.
                delay(ART_RETRY_MS)
            }
        }
    }
}

/**
 * Whether tiles run [GameArtEffect]: [overrides] holds the game overrides while Game art is on and a SteamGridDB key
 * is saved, null otherwise. One per graph, in snapshot state the tiles read in composition, so a tile holds no
 * coroutine or collector for game art; with the feature off only this one prefs collector exists, and only while
 * some tile is composed. While on, an app that stops counting as a game has its art forgotten after the tiles are
 * told, and [forgotten] then reloads that app's tiles so they show the icon. Main thread only.
 */
internal class GameArtGate(val graph: AppGraph) {
    val overrides = mutableStateOf<Map<AppKey, Boolean>?>(null)
    val forgotten = mutableStateMapOf<AppKey, Int>()
    private var users = 0
    private var scope: CoroutineScope? = null

    fun acquire() {
        if (users++ > 0) return
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        s.launch {
            graph.settings.prefs.featureOn(Feature.GAME_ART).collectLatest { on ->
                if (!on) {
                    overrides.value = null
                    return@collectLatest
                }
                // The graph gates gameArt on its own reading of these prefs, which may come later: wait for it.
                // collectLatest cancels the wait if the feature goes off again.
                var gameArt = graph.gameArt
                var waits = 0
                while (gameArt === GameArt.Off) {
                    if (waits++ == 0) yield() else delay(GRAPH_POLL_MS)
                    gameArt = graph.gameArt
                }
                var previous: Map<AppKey, Boolean>? = null
                combine(gameArt.hasKey, graph.library.gameOverrides) { key, ov -> key to ov }.collect { (key, ov) ->
                    val old = previous
                    previous = ov
                    overrides.value = if (key) ov else null
                    if (old == null) return@collect
                    for (k in old.keys + ov.keys) {
                        if (old[k] == ov[k] || ov[k] == true) continue
                        s.launch {
                            // Finishes even if the last tile leaves meanwhile, so the files never outlive the mark.
                            withContext(NonCancellable) { gameArt.forget(k) }
                            forgotten[k] = (forgotten[k] ?: 0) + 1
                        }
                    }
                }
            }
        }
    }

    fun release() {
        if (--users > 0) return
        scope?.cancel()
        scope = null
        overrides.value = null
    }
}

/** Poll interval while waiting for the graph to build game art after the feature turned on. */
private const val GRAPH_POLL_MS = 50L

internal val LocalGameArtGate = staticCompositionLocalOf<GameArtGate?> { null }

private val gatesByGraph = java.util.WeakHashMap<AppGraph, GameArtGate>()

private fun gameArtGate(graph: AppGraph): GameArtGate =
    gatesByGraph.getOrPut(graph) { GameArtGate(graph) }

@Preview(widthDp = 1200, heightDp = 500, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun AppTilePreview() = PreviewHost {
    val apps by PreviewGraph.apps.apps.collectAsState()
    Row(Modifier.padding(30.dp), horizontalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap)) {
        AppTile(apps[1], Modifier.size(Metro.Dimens.HeroWidth, Metro.Dimens.HeroHeight), hero = true, onMenu = {})
        AppTile(apps[2], Modifier.size(Metro.Dimens.TileUnit), onMenu = {})
    }
}
