package app.metro.launcher.ui.dashboard.panes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.ui.components.LocalPaneNear
import app.metro.launcher.ui.components.whileAtLeast
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.Capture
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.Pane
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.core.TileArt
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.statsId
import app.metro.launcher.core.gate
import app.metro.launcher.core.isOn
import app.metro.launcher.ui.components.IconTile
import app.metro.launcher.ui.components.ListRow
import app.metro.launcher.ui.components.LocalLaunchZoom
import app.metro.launcher.ui.components.MediaTile
import app.metro.launcher.ui.components.MetroTile
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewGraph
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.SectionHeader
import app.metro.launcher.ui.dashboard.PaneHost
import app.metro.launcher.ui.dashboard.PaneSpec
import app.metro.launcher.ui.dashboard.collectAsNullableState
import app.metro.launcher.ui.dashboard.panePlace
import app.metro.launcher.ui.dashboard.paneItem
import app.metro.launcher.ui.components.artPlaceholder
import app.metro.launcher.ui.dashboard.rememberEntrance
import app.metro.launcher.input.rememberFocusMemory
import app.metro.launcher.ui.components.tileContentColor
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.Metro
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Activity pane: a profile block, "Top games (last 30 days)", "Playtime (this week)" and recent screenshots.
 * Sections without data collapse and the rest close up. Null while the Activity feature is off (or prefs have not
 * loaded). Stats and captures come through [gate], so a switched-off feature never starts its source.
 */
private data class ActivityPrefsSlice(
    val loaded: Boolean,
    val activityOn: Boolean,
    val playStatsOn: Boolean,
    val capturesOn: Boolean,
    val profileName: String,
    val profilePictureVersion: Int,
)

@Composable
fun rememberActivityPane(onEvent: (NavEvent) -> Unit): PaneSpec? {
    val graph = LocalAppGraph.current
    val emit by rememberUpdatedState(onEvent)
    val slice by remember(graph) {
        graph.settings.prefs.map { p ->
            ActivityPrefsSlice(
                loaded = true,
                activityOn = p.isOn(Feature.ACTIVITY),
                playStatsOn = p.isOn(Feature.PLAY_STATS),
                capturesOn = p.isOn(Feature.ACTIVITY) && p.isOn(Feature.CAPTURES),
                profileName = p.profileName,
                profilePictureVersion = p.profilePictureVersion,
            )
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(ActivityPrefsSlice(false, false, false, false, "", 0))
    val activityOn = slice.activityOn
    val playStatsOn = slice.playStatsOn

    // Media access is granted in a system dialog (here or in What's on): re-read it on resume and after a request,
    // and restart the captures query once it is granted.
    var accessTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { accessTick++ }
    val capturesOn = slice.capturesOn
    val capturesAccess = remember(accessTick, capturesOn) { capturesOn && graph.captures.hasAccess }
    val requestCaptures = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { accessTick++ }

    val statsFlow = remember(graph) {
        gate<StatsSnapshot?>(graph.settings.prefs.featureOn(Feature.PLAY_STATS), null) { graph.stats.snapshot }
    }
    val capturesFlow = remember(graph, capturesAccess) {
        gate<List<Capture>>(graph.settings.prefs.featureOn(Feature.CAPTURES), emptyList()) {
            graph.captures.recent(video = false, limit = ActivityModel.MAX_SHOTS)
        }
    }
    val stats by statsFlow.collectAsStateWithLifecycle(initialValue = null)
    val captures by capturesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val apps by graph.apps.apps.collectAsStateWithLifecycle()

    // Usage access is granted in another screen: re-read it whenever the launcher comes back.
    var hasAccess by remember(playStatsOn) { mutableStateOf(playStatsOn && graph.usage.hasAccess) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (playStatsOn) hasAccess = graph.usage.hasAccess }

    if (!activityOn || !slice.loaded) return null

    // Stats are keyed by stats id: the package for apps, the ROM key for games launched from an emulator.
    val installed = remember(apps) { apps.groupBy { it.statsId }.mapValues { it.value.first() } }
    val content = remember(stats, installed, captures) {
        ActivityModel.build(stats, installed, captures, LocalDate.now().toEpochDay(), ZoneId.systemDefault())
    }
    val askScreenshots = capturesOn && !capturesAccess
    val layout = remember(content, askScreenshots) { ActivityModel.layout(content, askScreenshots) }
    val needsAccess = playStatsOn && stats == null && !hasAccess
    val profile = ProfileInfo(slice.profileName, graph.profile.pictureFile, slice.profilePictureVersion)
    val onAllowScreenshots = if (askScreenshots) ({ requestCaptures.launch(graph.captures.permissions) }) else null

    return remember(content, layout, needsAccess, profile, askScreenshots) {
        PaneSpec(Pane.ACTIVITY, "Activity", layout.width, PROFILE_KEY) { host, modifier ->
            ActivityPane(content, layout, profile, needsAccess, onAllowScreenshots, host, { emit(it) }, modifier)
        }
    }
}

/** The local profile as the pane draws it; the picture is re-read when [pictureVersion] changes. */
private data class ProfileInfo(val name: String, val pictureFile: File, val pictureVersion: Int)

/** Pane-local layout: the profile column at x=0, then each present section 60 further right. */
@Composable
private fun ActivityPane(
    content: ActivityContent,
    layout: ActivityLayout,
    profile: ProfileInfo,
    needsAccess: Boolean,
    onAllowScreenshots: (() -> Unit)?,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
    modifier: Modifier,
) {
    Box(modifier) {
        ProfileBlock(profile, content.profile, needsAccess, host, onEvent)
        layout.topGamesX?.let { TopGames(content.topGames, it, host, onEvent) }
        layout.playtimeX?.let { x -> content.playtime?.let { Playtime(it, x, host) } }
        layout.screenshotsX?.let { x ->
            if (onAllowScreenshots != null) AllowScreenshots(x, host, onAllowScreenshots) else Screenshots(content.screenshots, x, host)
        }
    }
}

// --- Profile -----------------------------------------------------------------------------------------------------

@Composable
private fun ProfileBlock(
    profile: ProfileInfo,
    stats: ProfileStats?,
    needsAccess: Boolean,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
) {
    val d = Metro.Dimens
    val graph = LocalAppGraph.current
    val onAccent = tileContentColor(LocalAccent.current, LocalTileAlpha.current)
    val openSettings = { onEvent(NavEvent.Open(Overlay.LauncherSettings)) }

    MetroTile(
        Modifier.paneItem(host, PROFILE_KEY, 0.dp, d.GridTop, d.ActivityProfileWidth, d.TileUnit),
        label = null,
        onClick = if (needsAccess) ({ graph.usage.openAccessSettings() }) else openSettings,
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = d.TileLabelStart, vertical = d.TileLabelBottom),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(profile.name, style = Metro.Type.MenuTitle.copy(color = onAccent), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            when {
                stats != null -> Column {
                    BasicText(stats.score, style = Metro.Type.Numeral.copy(color = onAccent), maxLines = 1, softWrap = false)
                    BasicText(stats.streak, style = Metro.Type.ListSubLine.copy(color = onAccent.copy(alpha = 0.75f)), maxLines = 1, softWrap = false)
                }
                needsAccess -> Column {
                    BasicText("Turn on play stats", style = Metro.Type.ListTitle.copy(color = onAccent), maxLines = 1, softWrap = false)
                    BasicText("Needs usage access", style = Metro.Type.ListSubLine.copy(color = onAccent.copy(alpha = 0.75f)), maxLines = 1, softWrap = false)
                }
                else -> Unit
            }
        }
    }

    val near = LocalPaneNear.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val picture by produceState<ImageBitmap?>(null, profile.pictureFile, profile.pictureVersion, near) {
        if (!near) return@produceState
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            value = withContext(Dispatchers.IO) {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                profile.pictureFile.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path, opts) }?.asImageBitmap()
            }
            try {
                awaitCancellation()
            } finally {
                value = null
            }
        }
    }
    val image = picture
    MetroTile(
        Modifier.paneItem(host, PICTURE_KEY, 0.dp, d.GridTop + d.Pitch, d.ActivityProfileWidth, d.ActivityProfileWidth),
        label = null,
        onClick = openSettings,
        seeThrough = image == null,
    ) {
        if (image != null) {
            Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            val initial = profile.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            BasicText(
                initial,
                style = Metro.Type.Numeral.copy(fontSize = MONOGRAM_SIZE, color = onAccent),
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

// --- Top games ---------------------------------------------------------------------------------------------------

@Composable
private fun TopGames(rows: List<TopGameRow>, x: Dp, host: PaneHost, onEvent: (NavEvent) -> Unit) {
    val d = Metro.Dimens
    SectionHeader("Top games (last 30 days)", Modifier.panePlace(host, x, d.SectionHeaderTop, TOP_GAMES_COLUMN))
    rows.forEachIndexed { i, row ->
        key(row.app.key) {
            TopGameItem(
                row, host,
                Modifier.paneItem(
                    host, "activity:game:${row.app.key.value}",
                    x, d.GridTop + (d.ListRowTall + d.TileGap) * i, d.ActivityTopGamesWidth, d.ListRowTall, TOP_GAMES_COLUMN,
                ),
                onMenu = { onEvent(NavEvent.Open(Overlay.AppMenu(row.app.key))) },
            )
        }
    }
}

@Composable
private fun TopGameItem(row: TopGameRow, host: PaneHost, modifier: Modifier, onMenu: () -> Unit) {
    val graph = LocalAppGraph.current
    val zoom = LocalLaunchZoom.current
    val entry = row.app
    val sidePx = with(LocalDensity.current) { Metro.Dimens.ListRowTall.roundToPx() }
    val near = LocalPaneNear.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var artVersion by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(graph, entry.key) {
        graph.gameArt.changed.collect { if (it == entry.key) artVersion++ }
    }
    val art by produceState<TileArt?>(null, entry.key, entry.lastUpdateTime, entry.rom?.emulatorPackage, artVersion, sidePx, near) {
        if (!near) return@produceState
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            value = try {
                graph.art.load(entry.key, sidePx, sidePx)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // Uninstalled mid-load or undecodable icon: keep the placeholder square.
            }
            try {
                awaitCancellation()
            } finally {
                value = null
            }
        }
    }
    val placed = remember { PlacedRef() }
    val artFill = artPlaceholder()
    val placeholder = if (art == null) artFill else Color.Transparent
    val context = androidx.compose.ui.platform.LocalContext.current
    val bridge = app.metro.launcher.unified.LocalUnifiedBridge.current
    val runProtected: (() -> Unit) -> Unit = { action ->
        val pg = bridge?.phoneGraph
        val isLocked = pg != null && (
            entry.key in pg.lockedAppKeys.value ||
                (entry.packageName.isNotEmpty() && entry.packageName in pg.lockedPackages.value)
            )
        val act = context as? android.app.Activity
        if (isLocked && pg != null && act != null) {
            pg.biometrics.authenticate(act, "Unlock ${entry.label}", onSuccess = action)
        } else {
            action()
        }
    }
    ListRow(
        modifier.onPlaced { placed.coordinates = it },
        title = entry.label,
        line1 = row.played,
        line2 = row.lastPlayed,
        onClick = { runProtected { zoom.launch(entry.key, placed.bounds(), art?.backgroundColor ?: artFill) } },
        onMenu = { runProtected(onMenu) },
    ) {
        Box(Modifier.fillMaxSize().background(placeholder)) { art?.let { GameArt(it) } }
    }
}

@Composable
private fun GameArt(art: TileArt) {
    val banner = art.banner
    if (banner != null) {
        Image(banner, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        return
    }
    art.background?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        ?: Box(Modifier.fillMaxSize().background(art.backgroundColor))
    Image(art.foreground, null, contentScale = ContentScale.None, alignment = Alignment.Center, modifier = Modifier.fillMaxSize())
}

private class PlacedRef {
    var coordinates: LayoutCoordinates? = null

    fun bounds(): Rect = coordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}

// --- Playtime ----------------------------------------------------------------------------------------------------

/** Not focusable: the week total over a "change from last week" line, then one bar row per earlier week. */
@Composable
private fun Playtime(content: PlaytimeContent, x: Dp, host: PaneHost) {
    val d = Metro.Dimens
    val accent = LocalAccent.current
    SectionHeader("Playtime (this week)", Modifier.panePlace(host, x, d.SectionHeaderTop, PLAYTIME_COLUMN))
    Column(
        Modifier
            .panePlace(host, x, d.GridTop, PLAYTIME_COLUMN)
            .size(d.ActivityPlaytimeWidth, d.ActivityPlaytimeHead)
            .background(Metro.Colors.RowFill)
            .padding(horizontal = d.TileLabelStart),
        verticalArrangement = Arrangement.Center,
    ) {
        BasicText(content.total, style = Metro.Type.Numeral, maxLines = 1, softWrap = false)
        BasicText(content.change, style = Metro.Type.ListSubLine, maxLines = 1, softWrap = false)
    }
    val top = d.GridTop + d.ActivityPlaytimeHead + d.TileGap
    content.rows.forEachIndexed { i, row ->
        Box(
            Modifier
                .panePlace(host, x, top + (d.ListRowShort + d.TileGap) * i, PLAYTIME_COLUMN)
                .size(d.ActivityPlaytimeWidth, d.ListRowShort)
                .background(Metro.Colors.RowFill),
        ) {
            if (row.fraction > 0f) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(row.fraction).background(Metro.Colors.accentDark(accent)))
            }
            Row(
                Modifier.fillMaxSize().padding(horizontal = d.TileLabelStart),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(row.label, style = Metro.Type.MenuLabel, maxLines = 1, softWrap = false)
                BasicText(row.duration, style = Metro.Type.ListTitle, maxLines = 1, softWrap = false)
            }
        }
    }
}

// --- Screenshots -------------------------------------------------------------------------------------------------

/** One 758x426 tile over two 376x210 tiles: newest first. */
@Composable
private fun Screenshots(shots: List<ShotTile>, x: Dp, host: PaneHost) {
    val d = Metro.Dimens
    SectionHeader("Screenshots", Modifier.panePlace(host, x, d.SectionHeaderTop, SHOTS_COLUMN))
    shots.forEachIndexed { i, shot ->
        val (tx, ty, w, h) = when (i) {
            0 -> Tile(x, d.GridTop, d.LargeMediaWidth, d.LargeMediaHeight)
            1 -> Tile(x, d.GridTop + d.LargeMediaHeight + d.TileGap, d.MediaSmallWidth, d.TileUnit)
            else -> Tile(x + d.MediaSmallWidth + d.TileGap, d.GridTop + d.LargeMediaHeight + d.TileGap, d.MediaSmallWidth, d.TileUnit)
        }
        ShotItem(shot, w, h, Modifier.paneItem(host, "activity:shot:$i", tx, ty, w, h, SHOTS_COLUMN))
    }
}

/** The captures feature is on but media access is missing: one action tile that asks for it (first use only). */
@Composable
private fun AllowScreenshots(x: Dp, host: PaneHost, onClick: () -> Unit) {
    val d = Metro.Dimens
    SectionHeader("Screenshots", Modifier.panePlace(host, x, d.SectionHeaderTop, SHOTS_COLUMN))
    IconTile(
        MetroIcons.Image, "Allow screenshots",
        Modifier.paneItem(host, ALLOW_SHOTS_KEY, x, d.GridTop, d.MediaSmallWidth, d.TileUnit, SHOTS_COLUMN),
        onClick = onClick,
    )
}

private data class Tile(val x: Dp, val y: Dp, val w: Dp, val h: Dp)

@Composable
private fun ShotItem(shot: ShotTile, w: Dp, h: Dp, modifier: Modifier) {
    val graph = LocalAppGraph.current
    val density = LocalDensity.current
    val near = LocalPaneNear.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val wPx = with(density) { w.roundToPx() }
    val hPx = with(density) { h.roundToPx() }
    val image by produceState<ImageBitmap?>(null, shot.capture, wPx, hPx, near) {
        if (!near) return@produceState
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            value = graph.captures.thumbnail(shot.capture, wPx, hPx)
            try {
                awaitCancellation()
            } finally {
                value = null
            }
        }
    }
    MediaTile(
        modifier,
        image = image,
        title = "Screenshot",
        subtitle = shot.age,
        onClick = { graph.captures.open(shot.capture) },
    )
}

// --- Constants ---------------------------------------------------------------------------------------------------

private const val PROFILE_KEY = "activity:profile"
private const val PICTURE_KEY = "activity:picture"
private const val ALLOW_SHOTS_KEY = "activity:allow-shots"
private val MONOGRAM_SIZE = 160.sp

/** Entrance stagger columns, one per section. */
private const val TOP_GAMES_COLUMN = 2
private const val PLAYTIME_COLUMN = 4
private const val SHOTS_COLUMN = 6

// --- Preview -----------------------------------------------------------------------------------------------------

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun ActivityPanePreview() = PreviewHost {
    val spec = rememberActivityPane {}
    if (spec != null) {
        val memory = rememberFocusMemory()
        val entrance = rememberEntrance(false)
        val host = remember { PaneHost(memory, {}, entrance) { _, _ -> } }
        Box(Modifier.padding(start = Metro.Dimens.LeftMargin)) { spec.content(host, Modifier) }
    }
}
