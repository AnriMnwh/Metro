package app.metro.launcher.unified

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metro.core.model.MetroNotification
import app.metro.core.model.NowPlaying
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.DeviceHardwareSnapshot
import app.metro.core.system.DeviceProfileDetector
import app.metro.core.system.MetroExperienceMode
import app.metro.core.ui.CoreFlipTileFaces
import app.metro.core.ui.MetroFonts
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.contentOnSurface
import app.metro.core.ui.rememberCoreTileTick
import app.metro.core.ui.resolveTileContentColor
import app.metro.launcher.core.Feature
import app.metro.launcher.core.GameStat
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.Pane
import app.metro.launcher.core.isOn
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.ui.components.LocalBurnIn
import app.metro.launcher.ui.components.MetroTile
import app.metro.launcher.ui.components.SectionHeader
import app.metro.launcher.ui.components.tileContentColor
import app.metro.launcher.ui.dashboard.PaneHost
import app.metro.launcher.ui.dashboard.paneItem
import app.metro.launcher.ui.dashboard.panePlace
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.Metro
import app.metro.phone.PhoneGraph
import app.metro.phone.data.BriefingEngine
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.data.WeatherSnapshot
import app.metro.phone.ui.components.MetroGlyph
import app.metro.phone.ui.components.MetroGlyphIcon
import app.metro.phone.ui.components.WeatherConditionIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class HandheldLiveHubKind { WEATHER, MUSIC, LIVE_SETTINGS }

data class UnifiedRuntimeBridge(
    val unifiedStore: UnifiedModeStore,
    val deviceDetector: DeviceProfileDetector,
    val phoneGraph: PhoneGraph,
    val onSwitchToPhone: () -> Unit,
    val onOpenLiveHub: (HandheldLiveHubKind) -> Unit,
    val onOpenModePicker: () -> Unit,
    val isLiveHubOpen: Boolean = false,
)

val LocalUnifiedBridge = compositionLocalOf<UnifiedRuntimeBridge?> { null }

/**
 * Per-tile hoisted live overlay data passed ONLY to HomePane / PinsPane tiles (never to CollectionScreen's 120Hz grid),
 * eliminating per-tile StateFlow collector storms and respecting Biometric Vault & Quiet Gaming privacy!
 */
data class LiveAppTileData(
    val enabled: Boolean,
    val cadenceMs: Long,
    val notifications: List<MetroNotification>,
    val hideNotificationBody: Boolean,
    val stat: GameStat?,
    val showNotifFlip: Boolean,
    val showGameStatsFlip: Boolean,
)

data class HoistedHandheldLiveState(
    val enabled: Boolean,
    val cadenceMs: Long,
    val quietGaming: Boolean,
    val showNotifFlip: Boolean,
    val showGameStatsFlip: Boolean,
    val hideNotificationBody: Boolean,
    val lockedPackages: Set<String>,
    val notificationsByPackage: Map<String, List<MetroNotification>>,
    val statsById: Map<String, GameStat>,
) {
    fun forApp(packageName: String, statsId: String): LiveAppTileData? {
        if (!enabled) return null
        if (packageName.isNotEmpty() && packageName in lockedPackages) return null
        val notifs = if (!quietGaming && packageName.isNotEmpty()) {
            notificationsByPackage["$packageName#0"].orEmpty()
                .filterNot { BriefingEngine.isSensitiveNotification(it, lockedPackages) }
        } else {
            emptyList()
        }
        val stat = statsById[statsId]
        if (notifs.isEmpty() && (stat == null || !showGameStatsFlip || stat.totalMs < 60_000L)) return null
        return LiveAppTileData(
            enabled = true,
            cadenceMs = cadenceMs,
            notifications = notifs,
            hideNotificationBody = hideNotificationBody,
            stat = stat,
            showNotifFlip = showNotifFlip,
            showGameStatsFlip = showGameStatsFlip,
        )
    }
}

/**
 * Hoists all Handheld Live Tile flows ONCE per pane (HomePane / PinsPane), gated on [Feature.PLAY_STATS]
 * so play stats are never instantiated when turned off!
 */
@Composable
internal fun rememberHoistedHandheldLiveState(): HoistedHandheldLiveState? {
    val bridge = LocalUnifiedBridge.current ?: return null
    val graph = LocalAppGraph.current
    val uPrefs by bridge.unifiedStore.prefs.collectAsState()
    if (!uPrefs.handheldLiveTilesEnabled) return null

    val hhPrefs by graph.settings.prefs.collectAsState(initial = LauncherPrefs())
    val phoneLoaded by bridge.phoneGraph.settings.loaded.collectAsState()
    val phonePrefs by bridge.phoneGraph.settings.prefs.collectAsState()
    val phoneHideBody = !phoneLoaded || phonePrefs.hideNotificationBody
    val lockedPkgs by bridge.phoneGraph.lockedPackages.collectAsState()
    val notifsByPkg by bridge.phoneGraph.notificationsByPackage.collectAsState()
    val statsFlow = remember(graph, hhPrefs.isOn(Feature.PLAY_STATS)) {
        if (hhPrefs.isOn(Feature.PLAY_STATS)) graph.stats.snapshot else flowOf(null)
    }
    val statsSnap by statsFlow.collectAsState(initial = null)

    return remember(uPrefs, phoneHideBody, lockedPkgs, notifsByPkg, statsSnap) {
        HoistedHandheldLiveState(
            enabled = uPrefs.handheldLiveTilesEnabled,
            cadenceMs = uPrefs.handheldLiveCadenceMs,
            quietGaming = uPrefs.handheldQuietGamingMode,
            showNotifFlip = uPrefs.handheldShowNotifFlip,
            showGameStatsFlip = uPrefs.handheldShowGameStatsFlip,
            hideNotificationBody = phoneHideBody,
            lockedPackages = lockedPkgs,
            notificationsByPackage = notifsByPkg,
            statsById = statsSnap?.totals.orEmpty(),
        )
    }
}

/**
 * Computes extra horizontal width required by the Handheld Live Tiles & Web columns on [HomePane].
 * Collapses the Live column completely when only Cloud & Web bookmarks are enabled.
 */
internal fun handheldLiveColumnWidth(prefs: UnifiedPrefs?): Dp {
    if (prefs == null || !prefs.handheldLiveTilesEnabled) return 0.dp
    val hasLiveCol = prefs.handheldShowMusicTile || prefs.handheldShowWeatherTile ||
        prefs.handheldShowClockBatteryTile || prefs.handheldShowCapturesTile ||
        prefs.handheldShowPhoneSwitchTile
    val hasWebCol = prefs.webBookmarks().isNotEmpty()
    if (!hasLiveCol && !hasWebCol) return 0.dp
    val d = Metro.Dimens
    val liveColW = if (hasLiveCol) d.SectionGap + (d.Pitch + d.TileUnit) else 0.dp
    val webColW = if (hasWebCol) d.SectionGap + d.WideTileWidth else 0.dp
    return liveColW + webColW
}

/**
 * Handheld Live Tiles section on [HomePane]:
 * - Wide Music / Now Playing Live Tile (drifting artist marquee + album art + play/pause)
 * - Live Weather Tile (3D flip between current temp & tomorrow's forecast)
 * - Live Clock & Controller Battery Tile (reads Bluetooth/USB controller battery %!)
 * - Ken Burns Captures Live Tile + Pinned Cloud Gaming / Web Bookmarks!
 */
@Composable
internal fun HandheldHomeLiveSection(
    startX: Dp,
    startColumn: Int,
    host: PaneHost,
    onEvent: (NavEvent) -> Unit,
) {
    val bridge = LocalUnifiedBridge.current ?: return
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val accent = LocalAccent.current
    val d = Metro.Dimens

    val uPrefs by bridge.unifiedStore.prefs.collectAsState()
    if (!uPrefs.handheldLiveTilesEnabled) return

    val hasLiveCol = uPrefs.handheldShowMusicTile || uPrefs.handheldShowWeatherTile ||
        uPrefs.handheldShowClockBatteryTile || uPrefs.handheldShowCapturesTile ||
        uPrefs.handheldShowPhoneSwitchTile
    val bookmarks = remember(uPrefs.handheldWebBookmarksRaw) { uPrefs.webBookmarks() }
    if (!hasLiveCol && bookmarks.isEmpty()) return

    val hhPrefs by graph.settings.prefs.collectAsState(initial = LauncherPrefs())
    val hw by bridge.deviceDetector.snapshot.collectAsState()
    val weather by bridge.phoneGraph.weather.weather.collectAsState()
    val phonePrefs by bridge.phoneGraph.settings.prefs.collectAsState()
    val nowPlaying by bridge.phoneGraph.nowPlayingState.collectAsState()
    val clockSnap by bridge.phoneGraph.clockBattery.snapshot.collectAsState()

    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val capturesEnabled = uPrefs.handheldShowCapturesTile && hhPrefs.isOn(Feature.CAPTURES)
    val capturesFlow = remember(graph, capturesEnabled, resumeTick) {
        if (capturesEnabled && graph.captures.hasAccess) graph.captures.recent(video = false, limit = 8) else flowOf(emptyList())
    }
    val captures by capturesFlow.collectAsState(initial = emptyList())

    val burnIn = LocalBurnIn.current
    val allowLive = uPrefs.handheldLiveCadenceMs > 0L && (burnIn == null || !burnIn.dimmed)
    val cadenceMs = uPrefs.handheldLiveCadenceMs.coerceAtLeast(3_000L)
    val liveColW = d.Pitch + d.TileUnit

    if (hasLiveCol) {
        SectionHeader("Live", Modifier.panePlace(host, startX, d.SectionHeaderTop, startColumn))

        var nextRow = 0
        if (uPrefs.handheldShowMusicTile) {
            HandheldMusicLiveTile(
                nowPlaying = nowPlaying,
                live = allowLive,
                accent = accent,
                onClick = {
                    if (nowPlaying != null) bridge.phoneGraph.nowPlaying.playPause()
                    else bridge.onOpenLiveHub(HandheldLiveHubKind.MUSIC)
                },
                onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.MUSIC) },
                modifier = Modifier.paneItem(
                    host, "hh_live_music",
                    startX, d.GridTop + d.Pitch * nextRow, liveColW, d.TileUnit,
                    column = startColumn,
                ),
            )
            nextRow++
        }

        val pairRow = nextRow
        var placedInPairRow = 0
        if (uPrefs.handheldShowWeatherTile) {
            HandheldWeatherLiveTile(
                weather = weather,
                fallbackCity = phonePrefs.weatherCity,
                live = allowLive,
                cadenceMs = cadenceMs,
                accent = accent,
                onClick = { bridge.onOpenLiveHub(HandheldLiveHubKind.WEATHER) },
                onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                modifier = Modifier.paneItem(
                    host, "hh_live_weather",
                    startX + d.Pitch * placedInPairRow, d.GridTop + d.Pitch * pairRow, d.TileUnit, d.TileUnit,
                    column = startColumn + placedInPairRow,
                ),
            )
            placedInPairRow++
        }
        if (uPrefs.handheldShowClockBatteryTile) {
            HandheldClockControllerLiveTile(
                timeText = clockSnap.timeText,
                dateText = clockSnap.dateText,
                deviceBattery = clockSnap.batteryPercent,
                charging = clockSnap.charging,
                hardware = hw,
                quietGaming = uPrefs.handheldQuietGamingMode,
                live = allowLive,
                cadenceMs = cadenceMs,
                accent = accent,
                onClick = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                modifier = Modifier.paneItem(
                    host, "hh_live_clock",
                    startX + d.Pitch * placedInPairRow, d.GridTop + d.Pitch * pairRow, d.TileUnit, d.TileUnit,
                    column = startColumn + placedInPairRow,
                ),
            )
            placedInPairRow++
        }
        if (placedInPairRow > 0) nextRow++

        if (nextRow < 3) {
            val showCaptures = uPrefs.handheldShowCapturesTile
            val showPhoneSwitch = uPrefs.handheldShowPhoneSwitchTile
            when {
                showCaptures && showPhoneSwitch -> {
                    HandheldCapturesLiveTile(
                        captures = captures,
                        live = allowLive,
                        cadenceMs = cadenceMs,
                        accent = accent,
                        onClick = {
                            val first = captures.firstOrNull()
                            if (hhPrefs.isOn(Feature.ACTIVITY)) {
                                onEvent(NavEvent.PaneFocused(Pane.ACTIVITY))
                            } else if (first != null) {
                                graph.captures.open(first)
                            } else {
                                onEvent(NavEvent.Open(Overlay.Guide))
                            }
                        },
                        onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                        modifier = Modifier.paneItem(
                            host, "hh_live_captures",
                            startX, d.GridTop + d.Pitch * nextRow, d.TileUnit, d.TileUnit,
                            column = startColumn,
                        ),
                    )
                    HandheldPhoneSwitchTile(
                        accent = accent,
                        onClick = { bridge.onSwitchToPhone() },
                        onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                        modifier = Modifier.paneItem(
                            host, "hh_live_phone_switch",
                            startX + d.Pitch, d.GridTop + d.Pitch * nextRow, d.TileUnit, d.TileUnit,
                            column = startColumn + 1,
                        ),
                    )
                }
                showCaptures -> {
                    HandheldCapturesLiveTile(
                        captures = captures,
                        live = allowLive,
                        cadenceMs = cadenceMs,
                        accent = accent,
                        onClick = {
                            val first = captures.firstOrNull()
                            if (hhPrefs.isOn(Feature.ACTIVITY)) {
                                onEvent(NavEvent.PaneFocused(Pane.ACTIVITY))
                            } else if (first != null) {
                                graph.captures.open(first)
                            } else {
                                onEvent(NavEvent.Open(Overlay.Guide))
                            }
                        },
                        onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                        modifier = Modifier.paneItem(
                            host, "hh_live_captures",
                            startX, d.GridTop + d.Pitch * nextRow, liveColW, d.TileUnit,
                            column = startColumn,
                        ),
                    )
                }
                showPhoneSwitch -> {
                    HandheldPhoneSwitchTile(
                        accent = accent,
                        onClick = { bridge.onSwitchToPhone() },
                        onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
                        modifier = Modifier.paneItem(
                            host, "hh_live_phone_switch",
                            startX, d.GridTop + d.Pitch * nextRow, liveColW, d.TileUnit,
                            column = startColumn,
                        ),
                    )
                }
            }
        }
    }

    if (bookmarks.isNotEmpty()) {
        val webX = if (hasLiveCol) startX + liveColW + d.SectionGap else startX
        val webCol = if (hasLiveCol) startColumn + 2 else startColumn
        SectionHeader("Web", Modifier.panePlace(host, webX, d.SectionHeaderTop, webCol))
        bookmarks.take(3).forEachIndexed { idx, bm ->
            MetroTile(
                modifier = Modifier.paneItem(
                    host, "hh_web_${idx}_${bm.url}",
                    webX, d.GridTop + d.Pitch * idx, d.WideTileWidth, d.TileUnit,
                    column = webCol,
                ),
                label = bm.title,
                onClick = {
                    val safeUrl = StartLayoutStore.normalizeBookmarkUrl(bm.url, autoPrefixHttps = false) ?: return@MetroTile
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, safeUrl.toUri())
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                onMenu = { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) },
            ) {
                val fg = tileContentColor(accent, LocalTileAlpha.current)
                val hostLabel = remember(bm.url) {
                    bm.url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
                }
                Column(Modifier.align(Alignment.TopStart).padding(18.dp)) {
                    BasicText(
                        text = "WEB",
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = fg.copy(alpha = 0.72f)),
                    )
                    BasicText(
                        text = hostLabel,
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 26.sp, color = fg),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HandheldMusicLiveTile(
    nowPlaying: NowPlaying?,
    live: Boolean,
    accent: Color,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val textMode = LocalTileTextColor.current
    val tileAlpha = LocalTileAlpha.current
    MetroTile(
        modifier = modifier,
        label = if (nowPlaying == null) "Music" else null,
        onClick = onClick,
        onMenu = onMenu,
        seeThrough = nowPlaying?.art == null,
        background = accent,
    ) {
        if (nowPlaying == null) {
            val emptyFg = tileContentColor(accent, tileAlpha)
            Column(Modifier.align(Alignment.TopStart).padding(18.dp)) {
                BasicText(
                    text = "NOW PLAYING",
                    style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = emptyFg.copy(alpha = 0.7f)),
                )
                BasicText(
                    text = "nothing playing",
                    style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 28.sp, color = emptyFg),
                )
            }
        } else {
            val art = nowPlaying.art
            if (art != null) {
                Image(bitmap = art, contentDescription = nowPlaying.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                val artScrim = if (textMode == TileTextColor.BLACK) Color.White.copy(alpha = 0.62f) else Color.Black.copy(alpha = 0.52f)
                Box(Modifier.fillMaxSize().background(artScrim))
            }
            val fg = if (art != null) resolveTileContentColor(textMode, Color.White) else tileContentColor(accent, tileAlpha)
            val driftRangePx = with(density) { 120.dp.toPx() }
            val driftState = if (live && nowPlaying.playing) {
                rememberInfiniteTransition(label = "hhMusic").animateFloat(
                    initialValue = 10f,
                    targetValue = -driftRangePx,
                    animationSpec = infiniteRepeatable(tween(10_500, easing = LinearEasing), RepeatMode.Reverse),
                    label = "hhMusicX",
                )
            } else {
                null
            }
            val marquee = nowPlaying.artist.ifEmpty { nowPlaying.appLabel }.lowercase()
            BasicText(
                text = "$marquee   $marquee",
                style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 58.sp, color = fg.copy(alpha = 0.22f)),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .graphicsLayer { translationX = driftState?.value ?: 10f },
            )
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(18.dp),
            ) {
                BasicText(
                    text = if (nowPlaying.playing) "▶ ${nowPlaying.appLabel}" else "⏸ ${nowPlaying.appLabel}",
                    style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = fg.copy(alpha = 0.78f)),
                )
                BasicText(
                    text = nowPlaying.title,
                    style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, color = fg),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (nowPlaying.artist.isNotEmpty()) {
                    BasicText(
                        text = nowPlaying.artist,
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 16.sp, color = fg.copy(alpha = 0.85f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HandheldWeatherLiveTile(
    weather: WeatherSnapshot?,
    fallbackCity: String,
    live: Boolean,
    cadenceMs: Long,
    accent: Color,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier,
) {
    val fg = tileContentColor(accent, LocalTileAlpha.current)
    val tick = rememberCoreTileTick("hh_weather", enabled = live && weather != null, basePeriodMs = cadenceMs)
    val showBack = live && weather != null && ((tick and 1) == 1)

    MetroTile(
        modifier = modifier,
        label = (weather?.city ?: fallbackCity).substringBefore(','),
        onClick = onClick,
        onMenu = onMenu,
        background = accent,
    ) {
        if (weather == null) {
            Column(Modifier.align(Alignment.TopStart).padding(16.dp)) {
                BasicText(
                    text = "WEATHER",
                    style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = fg.copy(alpha = 0.7f)),
                )
                BasicText("--°", style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 54.sp, color = fg))
            }
        } else {
            CoreFlipTileFaces(
                showBack = showBack,
                front = {
                    Box(Modifier.fillMaxSize().padding(16.dp)) {
                        WeatherConditionIcon(
                            condition = weather.condition,
                            tint = fg.copy(alpha = 0.88f),
                            modifier = Modifier.align(Alignment.TopEnd).size(42.dp),
                        )
                        Column(Modifier.align(Alignment.TopStart)) {
                            BasicText(
                                text = "${weather.tempDegrees}°",
                                style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 56.sp, lineHeight = 58.sp, color = fg),
                            )
                            BasicText(
                                text = weather.condition.label,
                                style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 16.sp, color = fg.copy(alpha = 0.85f)),
                                maxLines = 1,
                            )
                        }
                    }
                },
                back = {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BasicText(
                            text = "FORECAST",
                            style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = fg.copy(alpha = 0.72f)),
                        )
                        BasicText(
                            text = "H ${weather.highDegrees}°  L ${weather.lowDegrees}°",
                            style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = fg),
                        )
                        BasicText(
                            text = "Tomorrow: ${weather.tomorrowHigh}° · ${weather.tomorrowCondition.label}",
                            style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = fg.copy(alpha = 0.88f)),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun HandheldClockControllerLiveTile(
    timeText: String,
    dateText: String,
    deviceBattery: Int,
    charging: Boolean,
    hardware: DeviceHardwareSnapshot,
    quietGaming: Boolean,
    live: Boolean,
    cadenceMs: Long,
    accent: Color,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier,
) {
    val fg = tileContentColor(accent, LocalTileAlpha.current)
    val ctrl = hardware.activeController
    val tick = rememberCoreTileTick("hh_clock_ctrl", enabled = live, basePeriodMs = cadenceMs)
    val showBack = live && ((tick and 1) == 1)

    MetroTile(
        modifier = modifier,
        label = if (quietGaming) "Quiet Gaming ON" else dateText,
        onClick = onClick,
        onMenu = onMenu,
        background = accent,
    ) {
        CoreFlipTileFaces(
            showBack = showBack,
            front = {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(
                        text = timeText,
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 44.sp, lineHeight = 46.sp, color = fg),
                        maxLines = 1,
                    )
                    val battLine = if (charging) "Device $deviceBattery% ⚡" else "Device $deviceBattery%"
                    BasicText(
                        text = battLine,
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = fg.copy(alpha = 0.85f)),
                    )
                }
            },
            back = {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(
                        text = "CONTROLLER",
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = fg.copy(alpha = 0.72f)),
                    )
                    BasicText(
                        text = ctrl?.name ?: hardware.detectedForm.label,
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = fg),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val ctrlBatt = ctrl?.batteryPercent?.let { "$it%${if (ctrl.batteryCharging) " ⚡" else ""}" } ?: "Connected"
                    BasicText(
                        text = ctrlBatt,
                        style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 24.sp, color = fg),
                    )
                }
            },
        )
    }
}

@Composable
private fun HandheldCapturesLiveTile(
    captures: List<app.metro.core.model.Capture>,
    live: Boolean,
    cadenceMs: Long,
    accent: Color,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val tick = rememberCoreTileTick("hh_captures", enabled = live && captures.size > 1, basePeriodMs = cadenceMs)
    val current = if (captures.isNotEmpty()) captures[(tick and 0x7FFFFFFF) % captures.size] else null
    // Preserve previous ImageBitmap while next capture decodes so the tile NEVER flashes blank every tick!
    var bmp by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(current?.uri) {
        val c = current ?: run {
            bmp = null
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            CoreMediaStore.loadThumbnail(context, c.uri, 480, 270)
        }
        if (decoded != null) bmp = decoded
    }

    val kbState = if (live && bmp != null) {
        rememberInfiniteTransition(label = "hhCapKb").animateFloat(
            initialValue = 1.0f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(tween(7_200, easing = LinearEasing), RepeatMode.Reverse),
            label = "hhCapScale",
        )
    } else {
        null
    }

    MetroTile(
        modifier = modifier,
        label = "Captures (${captures.size})",
        onClick = onClick,
        onMenu = onMenu,
        seeThrough = bmp == null,
        background = accent,
        labelScrim = bmp != null,
    ) {
        val img = bmp
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = "Recent capture",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = kbState?.value ?: 1f
                        scaleX = s
                        scaleY = s
                    },
            )
        } else {
            BasicText(
                text = "No screenshots yet",
                style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 24.sp, color = tileContentColor(accent, LocalTileAlpha.current)),
                modifier = Modifier.align(Alignment.TopStart).padding(18.dp),
            )
        }
    }
}

/**
 * Live 3D-flipping content wrapper for HomePane / PinsPane [AppTile]s.
 * Reads ONLY hoisted [LiveAppTileData] (zero per-tile StateFlow collectors!), uses authentic [CoreFlipTileFaces],
 * draws high-contrast back faces with their own label, and respects Biometric Vault & Quiet Gaming privacy.
 */
@Composable
internal fun BoxScope.HandheldLiveAppTileContent(
    label: String,
    statsId: String,
    isHero: Boolean,
    liveData: LiveAppTileData?,
    onBackVisibleChanged: (Boolean) -> Unit,
    frontContent: @Composable BoxScope.() -> Unit,
) {
    if (liveData == null || !liveData.enabled) {
        LaunchedEffect(Unit) { onBackVisibleChanged(false) }
        frontContent()
        return
    }

    val burnIn = LocalBurnIn.current
    val allowFlip = liveData.cadenceMs > 0L && (burnIn == null || !burnIn.dimmed)
    val hasNotifFlip = liveData.showNotifFlip && liveData.notifications.isNotEmpty()
    val hasStatFlip = !hasNotifFlip && liveData.showGameStatsFlip && liveData.stat != null && liveData.stat.totalMs >= 60_000L

    val tick = rememberCoreTileTick(
        seedKey = "hh_tile_$statsId",
        enabled = allowFlip && (hasNotifFlip || hasStatFlip),
        basePeriodMs = liveData.cadenceMs.coerceAtLeast(3_500L),
    )
    val showBack = allowFlip && (hasNotifFlip || hasStatFlip) && ((tick and 0x7FFFFFFF) % 3 == 2)
    LaunchedEffect(showBack) { onBackVisibleChanged(showBack) }

    val accent = LocalAccent.current
    val fg = tileContentColor(accent)

    CoreFlipTileFaces(
        showBack = showBack,
        front = {
            frontContent()
            if (liveData.notifications.isNotEmpty()) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(accent)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    BasicText(
                        text = if (liveData.notifications.size > 99) "99+" else liveData.notifications.size.toString(),
                        style = TextStyle(
                            fontFamily = MetroFonts.Selawik,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = if (isHero) 20.sp else 16.sp,
                            color = fg,
                        ),
                    )
                }
            }
        },
        back = {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(accent)
                    .padding(if (isHero) 22.dp else 14.dp),
            ) {
                if (hasNotifFlip) {
                    val idx = ((tick and 0x7FFFFFFF) / 3) % liveData.notifications.size
                    val n = liveData.notifications[idx]
                    Column(
                        Modifier.align(Alignment.TopStart).padding(bottom = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BasicText(
                            text = n.title.ifEmpty { n.appLabel },
                            style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = if (isHero) 26.sp else 17.sp, color = fg),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val body = if (liveData.hideNotificationBody) {
                            "${liveData.notifications.size} new notification${if (liveData.notifications.size == 1) "" else "s"}"
                        } else {
                            n.text
                        }
                        if (body.isNotEmpty()) {
                            BasicText(
                                text = body,
                                style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = if (isHero) 20.sp else 14.sp, color = fg.copy(alpha = 0.88f)),
                                maxLines = if (isHero) 4 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else if (liveData.stat != null) {
                    val mins = (liveData.stat.totalMs / 60_000L).coerceAtLeast(1L)
                    val timeStr = if (mins >= 60) "${mins / 60}h ${mins % 60}m played" else "${mins}m played"
                    Column(
                        Modifier.align(Alignment.TopStart).padding(bottom = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BasicText(
                            text = "ACTIVITY",
                            style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = fg.copy(alpha = 0.72f)),
                        )
                        BasicText(
                            text = timeStr,
                            style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = if (isHero) 36.sp else 22.sp, color = fg),
                            maxLines = 1,
                        )
                    }
                }
                // Crisp self-contrasted bottom-left label on flipped back face
                BasicText(
                    text = label,
                    style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = if (isHero) 20.sp else 15.sp, color = fg.copy(alpha = 0.9f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
        },
    )
}

/**
 * Controller-friendly (D-pad / A / B + Touch) Flyout for Weather, Music, and Handheld Live Tile & Mode settings.
 * Traps D-pad focus cleanly inside the modal, blocks all pointer/drag bleed-through, and handles Back / B cleanly.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun HandheldLiveHubOverlay(
    kind: HandheldLiveHubKind,
    bridge: UnifiedRuntimeBridge,
    accent: Color,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uPrefs by bridge.unifiedStore.prefs.collectAsState()
    val phonePrefs by bridge.phoneGraph.settings.prefs.collectAsState()
    val weather by bridge.phoneGraph.weather.weather.collectAsState()
    val nowPlaying by bridge.phoneGraph.nowPlayingState.collectAsState()
    val hw by bridge.deviceDetector.snapshot.collectAsState()

    val closeFocusRequester = remember { FocusRequester() }
    val addBookmarkButtonFocus = remember { FocusRequester() }
    val bookmarkTitleFocus = remember { FocusRequester() }
    val inputModes = LocalInputModeManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    var addingBookmark by remember(kind) { mutableStateOf(false) }
    var bmTitle by remember(kind) { mutableStateOf("") }
    var bmUrl by remember(kind) { mutableStateOf("") }
    var bmError by remember(kind) { mutableStateOf<String?>(null) }

    fun cancelBookmarkForm() {
        keyboard?.hide()
        bmTitle = ""
        bmUrl = ""
        bmError = null
        addingBookmark = false
    }

    val handleBack: () -> Unit = {
        if (addingBookmark) cancelBookmarkForm() else onDismiss()
    }

    LaunchedEffect(kind) {
        withFrameNanos { }
        inputModes.requestInputMode(InputMode.Keyboard)
        FocusQuiet.hush()
        runCatching { closeFocusRequester.requestFocus() }
    }
    BackHandler(onBack = handleBack)

    val titleStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 36.sp, color = Color.White)
    val secStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.8.sp, color = accent)
    val bodyStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 16.sp, color = Color.White)

    Box(
        Modifier
            .fillMaxSize()
            .imePadding()
            .onPreviewKeyEvent { ev ->
                when (ev.key) {
                    Key.ButtonB, Key.Back, Key.Escape -> {
                        if (ev.type == KeyEventType.KeyUp) handleBack()
                        true
                    }
                    Key.ButtonL1, Key.ButtonR1, Key.ButtonY, Key.ButtonX -> true
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Scrim SIBLING behind the modal card: absorbs drags & dismisses on outside tap without cancelling button taps!
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xD9000000))
                .pointerInput(onDismiss) {
                    detectTapGestures(onTap = { onDismiss() })
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            ev.changes.forEach { if (!it.isConsumed) it.consume() }
                        }
                    }
                },
        )
        Column(
            Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth(0.88f)
                .background(Color(0xFF141414))
                .border(2.dp, accent)
                .focusGroup()
                .focusProperties {
                    onExit = {
                        if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange()
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val heading = when (kind) {
                    HandheldLiveHubKind.WEATHER -> "weather"
                    HandheldLiveHubKind.MUSIC -> "music"
                    HandheldLiveHubKind.LIVE_SETTINGS -> "live tiles & mode"
                }
                BasicText(heading, style = titleStyle)
                HubActionButton(
                    text = "close (B)",
                    accent = accent,
                    selected = false,
                    modifier = Modifier.focusRequester(closeFocusRequester),
                    onClick = onDismiss,
                )
            }

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (kind) {
                    HandheldLiveHubKind.WEATHER -> {
                        if (weather != null) {
                            BasicText(
                                text = "${weather!!.city}: ${weather!!.tempDegrees}° (${weather!!.condition.label}) · H ${weather!!.highDegrees}° / L ${weather!!.lowDegrees}°",
                                style = bodyStyle,
                            )
                        }
                        BasicText("SAVED CITIES", style = secStyle)
                        val cities = remember(phonePrefs.savedCitiesRaw, phonePrefs.weatherCity) { phonePrefs.savedCities() }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (c in cities.take(6)) {
                                HubActionButton(c.name, accent, selected = c.name == phonePrefs.weatherCity) {
                                    scope.launch {
                                        bridge.phoneGraph.settings.update { it.copy(weatherCity = c.name, weatherLat = c.lat, weatherLon = c.lon) }
                                        bridge.phoneGraph.weather.loadCachedOrFetch(c.name, c.lat, c.lon, phonePrefs.useCelsius, force = true)
                                    }
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HubActionButton(if (phonePrefs.useCelsius) "Switch to °F" else "Switch to °C", accent, selected = false) {
                                scope.launch {
                                    bridge.phoneGraph.settings.update { it.copy(useCelsius = !it.useCelsius) }
                                    bridge.phoneGraph.refreshLiveSources(forceWeather = true)
                                }
                            }
                            HubActionButton("Refresh forecast", accent, selected = true) {
                                bridge.phoneGraph.refreshLiveSources(forceWeather = true)
                            }
                        }
                    }

                    HandheldLiveHubKind.MUSIC -> {
                        val np = nowPlaying
                        if (np == null) {
                            BasicText("Nothing playing. Start music in any player to see controls here.", style = bodyStyle)
                        } else {
                            BasicText("${np.title} — ${np.artist}", style = bodyStyle)
                            BasicText("Player: ${np.appLabel}", style = bodyStyle.copy(color = Color(0xAAFFFFFF), fontSize = 14.sp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HubActionButton("⏮ Prev", accent, selected = false) { bridge.phoneGraph.nowPlaying.previous() }
                                HubActionButton(if (np.playing) "⏸ Pause" else "▶ Play", accent, selected = true) { bridge.phoneGraph.nowPlaying.playPause() }
                                HubActionButton("⏭ Next", accent, selected = false) { bridge.phoneGraph.nowPlaying.next() }
                                HubActionButton("Open Player", accent, selected = false) { bridge.phoneGraph.nowPlaying.open() }
                            }
                        }
                    }

                    HandheldLiveHubKind.LIVE_SETTINGS -> {
                        BasicText("EXPERIENCE MODE", style = secStyle)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (m in MetroExperienceMode.entries) {
                                HubActionButton(m.label.substringBefore(" ("), accent, selected = uPrefs.experienceMode == m) {
                                    scope.launch { bridge.unifiedStore.update { it.copy(experienceMode = m, modeChosen = true) } }
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HubActionButton("Switch to Phone Start", accent, selected = true) {
                                onDismiss()
                                bridge.onSwitchToPhone()
                            }
                            HubActionButton(
                                text = if (uPrefs.hybridInstantSwitch) "Controller: Instant Switch" else "Controller: Ask First",
                                accent = accent,
                                selected = false,
                            ) {
                                scope.launch { bridge.unifiedStore.update { it.copy(hybridInstantSwitch = !it.hybridInstantSwitch) } }
                            }
                            HubActionButton(
                                text = if (uPrefs.syncThemeAndWeather) "Sync Theme: ON" else "Sync Theme: OFF",
                                accent = accent,
                                selected = uPrefs.syncThemeAndWeather,
                            ) {
                                scope.launch { bridge.unifiedStore.update { it.copy(syncThemeAndWeather = !it.syncThemeAndWeather) } }
                            }
                        }

                        BasicText("LIVE TILES", style = secStyle)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HubActionButton("Live Tiles: ${if (uPrefs.handheldLiveTilesEnabled) "ON" else "OFF"}", accent, uPrefs.handheldLiveTilesEnabled) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldLiveTilesEnabled = !it.handheldLiveTilesEnabled) } }
                            }
                            HubActionButton("Quiet Gaming: ${if (uPrefs.handheldQuietGamingMode) "ON" else "OFF"}", accent, uPrefs.handheldQuietGamingMode) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldQuietGamingMode = !it.handheldQuietGamingMode) } }
                            }
                            HubActionButton("Playtime flip: ${if (uPrefs.handheldShowGameStatsFlip) "ON" else "OFF"}", accent, uPrefs.handheldShowGameStatsFlip) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldShowGameStatsFlip = !it.handheldShowGameStatsFlip) } }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HubActionButton("Music", accent, uPrefs.handheldShowMusicTile) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldShowMusicTile = !it.handheldShowMusicTile) } }
                            }
                            HubActionButton("Weather", accent, uPrefs.handheldShowWeatherTile) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldShowWeatherTile = !it.handheldShowWeatherTile) } }
                            }
                            HubActionButton("Clock + Gamepad", accent, uPrefs.handheldShowClockBatteryTile) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldShowClockBatteryTile = !it.handheldShowClockBatteryTile) } }
                            }
                            HubActionButton("Captures", accent, uPrefs.handheldShowCapturesTile) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldShowCapturesTile = !it.handheldShowCapturesTile) } }
                            }
                            HubActionButton("Phone Start Tile", accent, uPrefs.handheldShowPhoneSwitchTile) {
                                scope.launch { bridge.unifiedStore.update { it.copy(handheldShowPhoneSwitchTile = !it.handheldShowPhoneSwitchTile) } }
                            }
                        }

                        BasicText("WEB BOOKMARKS", style = secStyle)
                        val bookmarks = remember(uPrefs.handheldWebBookmarksRaw) { uPrefs.webBookmarks() }
                        var prevAddingBookmark by remember { mutableStateOf(false) }
                        var prevBookmarkCount by remember { mutableIntStateOf(bookmarks.size) }
                        LaunchedEffect(addingBookmark) {
                            if (addingBookmark) {
                                withFrameNanos { }
                                FocusQuiet.hush()
                                runCatching { bookmarkTitleFocus.requestFocus() }
                            } else if (prevAddingBookmark) {
                                withFrameNanos { }
                                FocusQuiet.hush()
                                val focusedAdd = runCatching { addBookmarkButtonFocus.requestFocus() }.getOrDefault(false)
                                if (!focusedAdd) runCatching { closeFocusRequester.requestFocus() }
                            }
                            prevAddingBookmark = addingBookmark
                        }
                        LaunchedEffect(bookmarks.size) {
                            if (bookmarks.size < prevBookmarkCount && !addingBookmark) {
                                withFrameNanos { }
                                FocusQuiet.hush()
                                val focusedAdd = runCatching { addBookmarkButtonFocus.requestFocus() }.getOrDefault(false)
                                if (!focusedAdd) runCatching { closeFocusRequester.requestFocus() }
                            }
                            prevBookmarkCount = bookmarks.size
                        }

                        if (bookmarks.isEmpty() && !addingBookmark) {
                            BasicText("Pin up to ${UnifiedPrefs.MAX_WEB_BOOKMARKS} websites as tiles on Home.", style = bodyStyle.copy(color = Color(0xAAFFFFFF), fontSize = 14.sp))
                        } else {
                            for (bm in bookmarks) {
                                val hostLabel = bm.url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF1E1E1E))
                                        .border(1.dp, Color(0x33FFFFFF))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                        BasicText(bm.title, style = bodyStyle.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        BasicText(hostLabel, style = bodyStyle.copy(color = Color(0x99FFFFFF), fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    HubActionButton("Remove", accent, selected = false) {
                                        val urlToRemove = bm.url
                                        scope.launch { bridge.unifiedStore.update { it.withRemovedBookmark(urlToRemove) } }
                                    }
                                }
                            }
                        }

                        if (addingBookmark) {
                            HubTextInput(
                                value = bmTitle,
                                onValueChange = { bmTitle = it; bmError = null },
                                placeholder = "Name (optional)",
                                accent = accent,
                                keyboardType = KeyboardType.Text,
                                focusRequester = bookmarkTitleFocus,
                            )
                            HubTextInput(
                                value = bmUrl,
                                onValueChange = { bmUrl = it; bmError = null },
                                placeholder = "https://example.com",
                                accent = accent,
                                keyboardType = KeyboardType.Uri,
                                onDone = { keyboard?.hide() },
                            )
                            bmError?.let { err ->
                                BasicText(err, style = bodyStyle.copy(color = Color(0xFFFF8A80), fontSize = 14.sp))
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HubActionButton("Save", accent, selected = true) {
                                    val titleToSave = bmTitle
                                    val urlToSave = bmUrl
                                    val next = uPrefs.withAddedBookmark(titleToSave, urlToSave)
                                    if (next == null) {
                                        bmError = "Enter a valid website address (not already added)."
                                    } else {
                                        keyboard?.hide()
                                        scope.launch { bridge.unifiedStore.update { it.withAddedBookmark(titleToSave, urlToSave) ?: it } }
                                        bmTitle = ""
                                        bmUrl = ""
                                        bmError = null
                                        addingBookmark = false
                                    }
                                }
                                HubActionButton("Cancel", accent, selected = false) {
                                    cancelBookmarkForm()
                                }
                            }
                        } else if (bookmarks.size < UnifiedPrefs.MAX_WEB_BOOKMARKS) {
                            HubActionButton(
                                text = "+ Add web bookmark",
                                accent = accent,
                                selected = false,
                                modifier = Modifier.focusRequester(addBookmarkButtonFocus),
                            ) {
                                bmError = null
                                addingBookmark = true
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubTextInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    accent: Color,
    keyboardType: KeyboardType,
    focusRequester: FocusRequester? = null,
    onDone: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    Box(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF1F1F1F))
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else Color(0x55FFFFFF))
            .onFocusChanged { focused = it.hasFocus }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            BasicText(
                text = placeholder,
                style = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = Color(0x77FFFFFF)),
                maxLines = 1,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = Color.White),
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = {
                keyboard?.hide()
                onDone()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onPreviewKeyEvent { ev ->
                    if (ev.key == Key.ButtonA || ev.key == Key.DirectionCenter) {
                        if (ev.type == KeyEventType.KeyUp) keyboard?.show()
                        true
                    } else {
                        false
                    }
                },
        )
    }
}

@Composable
private fun HubActionButton(
    text: String,
    accent: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val borderCol = when {
        focused -> Color.White
        selected -> accent
        else -> Color(0x99FFFFFF)
    }
    Box(
        modifier
            .background(if (selected) accent else Color.Transparent)
            .border(if (focused) 2.5.dp else 1.5.dp, borderCol)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { ev ->
                if (ev.key == Key.ButtonA || ev.key == Key.DirectionCenter || ev.key == Key.Enter) {
                    if (ev.type == KeyEventType.KeyUp) onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BasicText(
            text = text,
            style = TextStyle(
                fontFamily = MetroFonts.Selawik,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = if (selected) contentOnSurface(accent) else Color.White,
            ),
        )
    }
}

/**
 * First-class 1-tap tile inside the Handheld Dashboard layout to jump straight into Phone Start.
 */
@Composable
private fun HandheldPhoneSwitchTile(
    accent: Color,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fg = tileContentColor(accent, LocalTileAlpha.current)
    MetroTile(
        modifier = modifier,
        label = "Phone Start",
        onClick = onClick,
        onMenu = onMenu,
    ) {
        Box(Modifier.fillMaxSize().offset(y = (-14).dp), contentAlignment = Alignment.Center) {
            MetroGlyphIcon(
                glyph = MetroGlyph.PHONE,
                tint = fg,
                modifier = Modifier.size(64.dp),
            )
        }
    }
}
