package app.metro.phone.ui.tiles

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Bundle
import android.os.PersistableBundle
import android.util.SizeF
import android.view.View
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.metro.core.apps.ResolvedAppIcon
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.Capture
import app.metro.core.model.LiveProgressNotification
import app.metro.core.model.MetroNotification
import app.metro.core.model.NowPlaying
import app.metro.core.model.UiSound
import app.metro.core.system.ClockBatterySnapshot
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.CoreNotificationMapper
import app.metro.core.ui.MetroEasings
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.contentOnSurface
import app.metro.core.ui.resolveTileContentColor
import app.metro.core.ui.whileAtLeast
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.data.CalendarAgendaItem
import app.metro.phone.data.ContactTileAvatar
import app.metro.phone.data.DailyBriefingDigest
import app.metro.phone.data.NextUpRecommendation
import app.metro.phone.data.ScreenTimeSnapshot
import app.metro.phone.data.WeatherSnapshot
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.QuickActionType
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileIconStyle
import app.metro.phone.model.TileKind
import app.metro.phone.system.MetroWidgetHostView
import app.metro.phone.system.PhoneNotificationListener
import app.metro.phone.ui.components.LocalCutoutWallpaper
import app.metro.phone.ui.components.MetroGlyph
import app.metro.phone.ui.components.MetroGlyphIcon
import app.metro.phone.ui.components.WeatherConditionIcon
import app.metro.phone.ui.components.glyph
import app.metro.phone.ui.components.wpCutoutTileBackground
import app.metro.phone.ui.motion.metroTilt
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.LiveTileCadence
import app.metro.phone.ui.theme.LocalHeaderEra
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.NotificationBadgeStyle
import app.metro.phone.ui.theme.PhoneDimens
import app.metro.phone.ui.theme.PhoneMotion
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.TileLabelMode
import app.metro.phone.ui.theme.WallpaperStyle
import app.metro.phone.ui.theme.eraCase
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
private fun rememberOrganicTileTick(seedKey: String, enabled: Boolean, basePeriodMs: Long = 5_200L): Int {
    var tick by remember(seedKey) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(seedKey, enabled, lifecycle) {
        if (!enabled) return@LaunchedEffect
        val hash = abs(seedKey.hashCode())
        val initialDelay = 1_400L + (hash % 3_800)
        val period = basePeriodMs + (hash % 2_400)
        lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
            delay(initialDelay)
            while (true) {
                tick++
                delay(period)
            }
        }
    }
    return tick
}

@Composable
private fun FlipTileFaces(
    showBack: Boolean,
    front: @Composable BoxScope.() -> Unit,
    back: @Composable BoxScope.() -> Unit,
) {
    val angle = remember { Animatable(0f) }
    var renderedBack by remember { mutableStateOf(showBack) }

    LaunchedEffect(showBack) {
        if (showBack == renderedBack) {
            if (angle.value != 0f) {
                angle.animateTo(0f, tween(PhoneMotion.LiveFlipHalfMs, easing = MetroEasings.TurnstileIn))
            }
            return@LaunchedEffect
        }
        angle.animateTo(90f, tween(PhoneMotion.LiveFlipHalfMs, easing = MetroEasings.TurnstileOut))
        renderedBack = showBack
        angle.snapTo(-90f)
        angle.animateTo(0f, tween(PhoneMotion.LiveFlipHalfMs, easing = MetroEasings.TurnstileIn))
    }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                rotationX = angle.value
                cameraDistance = 14f * density
            },
    ) {
        if (renderedBack) back() else front()
    }
}

@Composable
private fun PeekSlideFaces(
    showBack: Boolean,
    front: @Composable BoxScope.() -> Unit,
    back: @Composable BoxScope.() -> Unit,
) {
    val fraction by animateFloatAsState(
        targetValue = if (showBack) 1f else 0f,
        animationSpec = tween(PhoneMotion.LivePeekSlideMs, easing = MetroEasings.TurnstileIn),
        label = "peekSlide",
    )
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = -size.height * fraction },
            content = front,
        )
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = size.height * (1f - fraction) },
            content = back,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MetroStartTileView(
    tile: StartTile,
    colSpan: Int,
    rowSpan: Int,
    widthDp: Dp,
    heightDp: Dp,
    prefs: PhonePrefs,
    appsByKey: Map<AppKey, AppEntry>,
    notifsByPkg: Map<String, List<MetroNotification>>,
    totalNotifCount: Int,
    liveProgressByPkg: Map<String, LiveProgressNotification>,
    clockSnap: ClockBatterySnapshot,
    torchOn: Boolean,
    audioRoute: String?,
    nowPlaying: NowPlaying?,
    calendarItems: List<CalendarAgendaItem>,
    weatherSnap: WeatherSnapshot?,
    contacts: List<ContactTileAvatar>,
    photos: List<Capture>,
    screenTime: ScreenTimeSnapshot?,
    activeFocus: FocusProfile,
    briefingDigest: DailyBriefingDigest?,
    nextUp: NextUpRecommendation?,
    lockedKeys: Set<AppKey> = emptySet(),
    lockedPkgs: Set<String> = emptySet(),
    overlayOpen: Boolean,
    editMode: Boolean,
    isSelectedForEdit: Boolean,
    isDragging: Boolean = false,
    dragHandlesLongPress: Boolean = false,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onUnpin: () -> Unit,
    onResize: () -> Unit,
    onOpenShutter: (() -> Unit)? = null,
    isShutterExpanded: Boolean = false,
    controllerConnected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val density = LocalDensity.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val quietMuted = activeFocus == FocusProfile.QUIET_NIGHT

    val appKey = (tile.kind as? TileKind.App)?.appKey
    val appEntry = appKey?.let { appsByKey[it] }
    val shortcutHostKey = (tile.kind as? TileKind.AppShortcut)?.let { sc ->
        appsByKey.values.firstOrNull { it.packageName == sc.packageName }?.key
    }
    val iconLookupKey = appKey ?: shortcutHostKey
    val iconPx = with(density) { (minOf(widthDp, heightDp) * 0.56f).toPx().roundToInt().coerceIn(48, 256) }
    var resolvedIcon by remember(iconLookupKey, iconPx, prefs.iconPackPackage) {
        mutableStateOf(iconLookupKey?.let { graph.icons.peek(it, iconPx) })
    }

    LaunchedEffect(iconLookupKey, iconPx, prefs.iconPackPackage) {
        if (iconLookupKey != null && resolvedIcon == null) {
            resolvedIcon = graph.icons.load(iconLookupKey, iconPx)
        }
    }

    var customPhoto by remember(tile.id, tile.customImageVersion) {
        val cacheKey = if (tile.customImageVersion > 0) "${tile.id}#${tile.customImageVersion}" else null
        mutableStateOf(cacheKey?.let { graph.tileArtCache.get(it) })
    }
    LaunchedEffect(tile.id, tile.customImageVersion, widthDp, heightDp) {
        if (tile.customImageVersion <= 0) {
            customPhoto = null
            return@LaunchedEffect
        }
        val cacheKey = "${tile.id}#${tile.customImageVersion}"
        graph.tileArtCache.get(cacheKey)?.let {
            customPhoto = it
            return@LaunchedEffect
        }
        val targetPx = with(density) { maxOf(widthDp, heightDp).toPx().roundToInt().coerceIn(160, 720) }
        val decoded = withContext(Dispatchers.IO) {
            val f = graph.settings.tileImageFile(tile.id)
            if (!f.exists()) return@withContext null
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxSide / (sample * 2) >= targetPx) sample *= 2
                BitmapFactory.decodeFile(
                    f.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) graph.tileArtCache.put(cacheKey, decoded)
        customPhoto = decoded
    }

    val isSectionHeader = tile.kind is TileKind.SectionHeader
    val hasCustomPhoto = customPhoto != null && !isSectionHeader

    val wp = LocalCutoutWallpaper.current
    val overDimmedWallpaper = prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT ||
        prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER
    val baseAccent = when (val override = tile.customAccentArgb) {
        null -> scheme.accent
        StartTile.BRAND_COLOR_SENTINEL -> resolvedIcon?.brandColor ?: scheme.accent
        StartTile.TRANSPARENT_GLASS_SENTINEL -> if (scheme.isLight && !overDimmedWallpaper) Color.Black else Color.White
        StartTile.SURFACE_COLOR_SENTINEL -> scheme.surface
        else -> Color(override)
    }
    val isGlassOverride = tile.customAccentArgb == StartTile.TRANSPARENT_GLASS_SENTINEL
    val tileFillAlpha = when {
        isSectionHeader -> 0f
        tile.customAlpha != null -> tile.customAlpha
        isGlassOverride -> 0.14f
        tile.kind is TileKind.InstallPlaceholder -> 0.24f
        overDimmedWallpaper -> prefs.tileAlpha
        else -> 1f
    }
    val solidFill = baseAccent.copy(alpha = tileFillAlpha)

    // Keep AUTO_GLYPH app tiles cutout-eligible while icon is loading (resolvedIcon == null) to prevent a solid-accent flash.
    val useFullBleedAppIcon = tile.kind is TileKind.App &&
        (tile.iconStyle == TileIconStyle.FULL_ICON || (resolvedIcon != null && resolvedIcon?.monochromeGlyph == null))
    val isCutoutMode = prefs.wallpaperStyle == WallpaperStyle.WP81_CUTOUT_PARALLAX ||
        prefs.wallpaperStyle == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT
    val cutoutEligible = isCutoutMode &&
        !isSectionHeader &&
        !hasCustomPhoto &&
        tile.customAccentArgb == null &&
        tile.customAlpha == null &&
        !useFullBleedAppIcon &&
        tile.kind !is TileKind.Photos &&
        tile.kind !is TileKind.Widget &&
        tile.kind !is TileKind.InstallPlaceholder
    val cutoutActive = cutoutEligible && wp.bitmap != null
    val contrastBackdrop = if (overDimmedWallpaper) Color(0xFF1A1A1A) else scheme.canvas

    val autoContentColor = when {
        isSectionHeader -> scheme.textPrimary
        hasCustomPhoto || cutoutActive || tile.kind is TileKind.InstallPlaceholder -> Color.White
        isGlassOverride -> if (overDimmedWallpaper) Color.White else scheme.textPrimary
        else -> contentOnSurface(baseAccent, tileFillAlpha, backdrop = contrastBackdrop)
    }
    val contentColor = if (isSectionHeader) {
        scheme.textPrimary
    } else {
        resolveTileContentColor(prefs.tileTextColor, autoContentColor)
    }

    val tileShape = if (prefs.tileCornerRadiusDp > 0) RoundedCornerShape(prefs.tileCornerRadiusDp.dp) else null
    val iconScale = (prefs.iconScalePct / 100f).coerceIn(0.75f, 1.30f)
    val isSmallTile = colSpan == 1 && rowSpan == 1
    val effectiveShowLabel = tile.showLabel && when (prefs.tileLabelMode) {
        TileLabelMode.ALL_EXCEPT_SMALL -> !isSmallTile
        TileLabelMode.ALWAYS_SHOW -> true
        TileLabelMode.ALWAYS_HIDE -> false
    }

    val editScale by animateFloatAsState(
        targetValue = when {
            isDragging -> 1.06f
            !editMode -> 1f
            isSelectedForEdit -> 1.02f
            else -> 0.945f
        },
        animationSpec = tween(160, easing = MetroEasings.MetroDecelerate),
        label = "editScale",
    )

    val widgetKind = tile.kind as? TileKind.Widget
    val widgetInfo = remember(widgetKind?.appWidgetId) {
        widgetKind?.let { graph.widgets.manager.getAppWidgetInfo(it.appWidgetId) }
    }
    val interactiveWidget = widgetKind != null && widgetInfo != null && !tile.biometricLocked && !editMode

    Box(modifier = modifier.size(widthDp, heightDp)) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = editScale
                    scaleY = editScale
                    alpha = when {
                        isDragging -> 0.96f
                        editMode && !isSelectedForEdit -> 0.72f
                        else -> 1f
                    }
                    shadowElevation = if (isDragging) 18.dp.toPx() else 0f
                }
                .metroTilt(
                    enabled = !editMode && !interactiveWidget && !overlayOpen,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    hapticOnPress = prefs.hapticTilt,
                )
                .then(if (tileShape != null) Modifier.clip(tileShape) else Modifier.clipToBounds())
                .wpCutoutTileBackground(enabled = cutoutEligible, fallbackColor = solidFill)
                .then(
                    when {
                        isDragging -> if (tileShape != null) Modifier.border(2.5.dp, scheme.accent, tileShape) else Modifier.border(2.5.dp, scheme.accent)
                        editMode && isSelectedForEdit -> if (tileShape != null) Modifier.border(2.dp, scheme.textPrimary, tileShape) else Modifier.border(2.dp, scheme.textPrimary)
                        isGlassOverride -> if (tileShape != null) Modifier.border(1.dp, scheme.textPrimary.copy(alpha = 0.28f), tileShape) else Modifier.border(1.dp, scheme.textPrimary.copy(alpha = 0.28f))
                        tile.kind is TileKind.InstallPlaceholder -> if (tileShape != null) Modifier.border(1.5.dp, scheme.accent.copy(alpha = 0.7f), tileShape) else Modifier.border(1.5.dp, scheme.accent.copy(alpha = 0.7f))
                        else -> Modifier
                    },
                )
                .then(
                    if (interactiveWidget || overlayOpen) {
                        Modifier
                    } else if (dragHandlesLongPress) {
                        Modifier.clickable(onClick = onTap)
                    } else {
                        Modifier.combinedClickable(
                            onClick = onTap,
                            onLongClick = onLongPress,
                        )
                    },
                ),
        ) {
            val photoBackdrop = customPhoto
            if (photoBackdrop != null && !isSectionHeader) {
                val scrimBase = if (prefs.tileTextColor == TileTextColor.BLACK) Color.White else Color.Black
                Image(
                    bitmap = photoBackdrop,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to scrimBase.copy(alpha = 0.12f),
                                0.55f to scrimBase.copy(alpha = 0.18f),
                                1f to scrimBase.copy(alpha = 0.62f),
                            ),
                        ),
                )
            }
            val isTileBiometricLocked = tile.biometricLocked ||
                (appEntry != null && (appEntry.key in lockedKeys || appEntry.packageName in lockedPkgs))
            val allowLiveMotion = tile.liveEnabled &&
                prefs.liveTileCadence != LiveTileCadence.OFF &&
                !isTileBiometricLocked &&
                !quietMuted &&
                !editMode &&
                !overlayOpen &&
                isResumed
            when (val k = tile.kind) {
                is TileKind.App -> {
                    val profilePkgKey = appEntry?.let { "${it.packageName}#${it.userSerial}" }
                    AppLiveTileContent(
                        label = tile.customLabel ?: appEntry?.label ?: k.appKey.value.substringAfterLast('.'),
                        showLabel = effectiveShowLabel,
                        iconScale = iconScale,
                        badgeStyle = prefs.badgeStyle,
                        flipPeriodMs = prefs.liveTileCadence.intervalMs.coerceAtLeast(3_000L),
                        colSpan = colSpan,
                        rowSpan = rowSpan,
                        icon = resolvedIcon,
                        iconStyle = tile.iconStyle,
                        notifications = if (prefs.liveTileNotifications && tile.liveEnabled && !isTileBiometricLocked && !quietMuted && profilePkgKey != null) {
                            notifsByPkg[profilePkgKey].orEmpty()
                        } else {
                            emptyList()
                        },
                        liveProgress = if (!isTileBiometricLocked && profilePkgKey != null) liveProgressByPkg[profilePkgKey] else null,
                        hideBody = prefs.hideNotificationBody,
                        isWorkProfile = appEntry?.isWorkProfile == true,
                        editMode = editMode,
                        allowLive = allowLiveMotion,
                        contentColor = contentColor,
                        tileSeed = tile.id,
                        onOpenShutter = onOpenShutter,
                    )
                }
                is TileKind.AppPair -> AppPairTileContent(
                    pair = k,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    iconPx = iconPx,
                    contentColor = contentColor,
                    iconPackKey = prefs.iconPackPackage,
                )
                is TileKind.LiveFolder -> LiveFolderTileContent(
                    folder = k,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contentColor = contentColor,
                    cutout = cutoutEligible,
                    live = allowLiveMotion,
                    tileSeed = tile.id,
                )
                TileKind.PeopleHub -> PeopleHubTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contacts = contacts,
                    showPhotos = prefs.peopleShowPhotos,
                    contentColor = contentColor,
                    tileTextColor = prefs.tileTextColor,
                    live = allowLiveMotion,
                    tileSeed = tile.id,
                )
                TileKind.Photos -> PhotosLiveTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    photos = photos,
                    contentColor = contentColor,
                    tileTextColor = prefs.tileTextColor,
                    live = allowLiveMotion,
                    tileSeed = tile.id,
                )
                TileKind.Music -> MusicLiveTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    nowPlaying = if (tile.biometricLocked) null else nowPlaying,
                    showAlbumArt = prefs.musicShowAlbumArt,
                    marqueeEnabled = prefs.musicMarqueeEnabled,
                    contentColor = contentColor,
                    tileTextColor = prefs.tileTextColor,
                    live = allowLiveMotion,
                    editMode = editMode,
                    onPrevious = { graph.nowPlaying.previous() },
                    onPlayPause = { graph.nowPlaying.playPause() },
                    onNext = { graph.nowPlaying.next() },
                )
                TileKind.Calendar -> CalendarLiveTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    clock = clockSnap,
                    agenda = if (tile.biometricLocked) emptyList() else calendarItems,
                    hasPermission = graph.calendar.hasPermission,
                    contentColor = contentColor,
                    live = allowLiveMotion,
                    tileSeed = tile.id,
                )
                TileKind.Weather -> WeatherLiveTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    weather = weatherSnap,
                    hour24 = remember(clockSnap.timeText) { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
                    allowAmbientBackdrop = !cutoutActive &&
                        !hasCustomPhoto &&
                        !overDimmedWallpaper &&
                        tile.customAccentArgb == null &&
                        tile.customAlpha == null,
                    editMode = editMode,
                    fallbackCity = app.metro.phone.data.WeatherSource.sanitizeDisplayCity(prefs.weatherCity),
                    contentColor = contentColor,
                    tileTextColor = prefs.tileTextColor,
                    live = allowLiveMotion,
                    tileSeed = tile.id,
                )
                TileKind.ClockBattery -> ClockBatteryTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    clock = clockSnap,
                    audioRoute = audioRoute,
                    contentColor = contentColor,
                )
                TileKind.ScreenTime -> ScreenTimeTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    snapshot = screenTime,
                    hasAccess = graph.screenTime.hasAccess,
                    contentColor = contentColor,
                )
                TileKind.FocusToggle -> FocusToggleTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    activeFocus = activeFocus,
                    contentColor = contentColor,
                )
                TileKind.DailyBriefing -> DailyBriefingTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    digest = briefingDigest,
                    locked = tile.biometricLocked,
                    contentColor = contentColor,
                )
                TileKind.ContextualNextUp -> ContextualNextUpTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    recommendation = nextUp,
                    locked = tile.biometricLocked,
                    contentColor = contentColor,
                    iconPackKey = prefs.iconPackPackage,
                )
                is TileKind.QuickAction -> {
                    val liveBrightness = if (k.action == QuickActionType.BRIGHTNESS) {
                        graph.actions.brightness.collectAsState().value
                    } else {
                        0f
                    }
                    QuickActionTileContent(
                        action = k.action,
                        colSpan = colSpan,
                        rowSpan = rowSpan,
                        torchOn = torchOn,
                        brightness = liveBrightness,
                        notifCount = totalNotifCount,
                        contentColor = contentColor,
                    )
                }
                is TileKind.Widget -> WidgetLiveTileContent(
                    widgetId = k.appWidgetId,
                    label = k.label,
                    hasProviderInfo = widgetInfo != null,
                    widthDp = widthDp,
                    heightDp = heightDp,
                    editMode = editMode,
                    locked = tile.biometricLocked,
                    monochrome = tile.widgetMonochrome,
                    contentColor = contentColor,
                    onTap = onTap,
                    onLongPress = onLongPress,
                )
                is TileKind.InstallPlaceholder -> InstallPlaceholderTileContent(
                    placeholder = k,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contentColor = contentColor,
                )
                is TileKind.WebBookmark -> WebBookmarkTileContent(
                    title = tile.customLabel ?: k.title,
                    url = k.url,
                    showLabel = effectiveShowLabel,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contentColor = contentColor,
                )
                is TileKind.DirectContact -> DirectContactTileContent(
                    name = tile.customLabel ?: k.name,
                    phoneNumber = k.phoneNumber,
                    showLabel = effectiveShowLabel,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contentColor = contentColor,
                )
                is TileKind.AppShortcut -> AppShortcutTileContent(
                    label = tile.customLabel ?: k.label,
                    icon = resolvedIcon,
                    iconScale = iconScale,
                    showLabel = effectiveShowLabel,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contentColor = contentColor,
                )
                is TileKind.SectionHeader -> SectionHeaderTileContent(
                    title = (tile.customLabel ?: k.title).eraCase(LocalHeaderEra.current),
                    accentColor = if (tile.customAccentArgb != null && tile.customAccentArgb > 0) Color(tile.customAccentArgb) else scheme.accent,
                    textColor = scheme.textPrimary,
                )
                TileKind.SwitchToHandheld -> SwitchToHandheldTileContent(
                    label = tile.customLabel ?: "Handheld mode",
                    showLabel = effectiveShowLabel,
                    controllerConnected = controllerConnected,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    contentColor = contentColor,
                )
                TileKind.LiveActivity -> LiveActivityTileContent(
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    liveProgressByPkg = liveProgressByPkg,
                    lockedPkgs = lockedPkgs,
                    privateSpaceSerials = remember(appsByKey) {
                        appsByKey.values.filter { it.isPrivateSpace }.map { it.userSerial }.toSet()
                    },
                    locked = tile.biometricLocked,
                    contentColor = contentColor,
                    showLabel = effectiveShowLabel,
                    customLabel = tile.customLabel,
                )
            }

            if (tile.biometricLocked) {
                BasicText(
                    text = "🔒",
                    style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.88f)),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 6.dp),
                )
            } else if (onOpenShutter != null && !editMode && !overlayOpen && !isSmallTile && !isSectionHeader) {
                // Subtle bottom-right Metro shutter peek trigger (1-tap inline drawer without breaking vertical scroll)
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .clickable {
                            graph.sounds.play(if (isShutterExpanded) UiSound.FLYOUT_CLOSE else UiSound.FLYOUT_OPEN)
                            onOpenShutter()
                        }
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                ) {
                    BasicText(
                        text = if (isShutterExpanded) "⌄" else "⌃",
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = if (isShutterExpanded) 0.95f else 0.58f)),
                    )
                }
            }
        }

        if (editMode && isSelectedForEdit && !isDragging) {
            TileEditCornerPins(
                onUnpin = onUnpin,
                onResize = onResize,
            )
        }
    }
}

@Composable
private fun BoxScope.TileEditCornerPins(
    onUnpin: () -> Unit,
    onResize: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    val pinBg = scheme.textPrimary
    val pinFg = scheme.canvas
    val sz = PhoneDimens.EditPinDiameter

    // Classic WP 8.1 / W10M 2-corner edit pins: top-right Unpin, bottom-right Resize
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .offset(x = 6.dp, y = (-6).dp)
            .size(sz)
            .clip(CircleShape)
            .background(pinBg)
            .clickable(onClick = onUnpin),
        contentAlignment = Alignment.Center,
    ) {
        MetroGlyphIcon(MetroGlyph.CLOSE, tint = pinFg, modifier = Modifier.size(14.dp))
    }

    Box(
        Modifier
            .align(Alignment.BottomEnd)
            .offset(x = 6.dp, y = 6.dp)
            .size(sz)
            .clip(CircleShape)
            .background(pinBg)
            .clickable(onClick = onResize),
        contentAlignment = Alignment.Center,
    ) {
        MetroGlyphIcon(MetroGlyph.RESIZE, tint = pinFg, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun BoxScope.StandardTileBottomLabel(text: String, color: Color, visible: Boolean, reserveEndForShutter: Boolean = true) {
    if (!visible) return
    BasicText(
        text = text,
        style = PhoneType.TileLabel.copy(color = color),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 8.dp, end = if (reserveEndForShutter) 26.dp else 8.dp, bottom = 6.dp),
    )
}

// --- 1. Universal App + Live Progress + Smart OTP / Action Notification Live Tile ----------------------------------

@Composable
private fun BoxScope.AppLiveTileContent(
    label: String,
    showLabel: Boolean,
    iconScale: Float,
    badgeStyle: NotificationBadgeStyle,
    flipPeriodMs: Long,
    colSpan: Int,
    rowSpan: Int,
    icon: ResolvedAppIcon?,
    iconStyle: TileIconStyle,
    notifications: List<MetroNotification>,
    liveProgress: LiveProgressNotification?,
    hideBody: Boolean,
    isWorkProfile: Boolean,
    editMode: Boolean,
    allowLive: Boolean,
    contentColor: Color,
    tileSeed: String,
    onOpenShutter: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val graph = LocalPhoneGraph.current
    val isSmall = colSpan == 1 && rowSpan == 1

    if (!isSmall && liveProgress != null) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                BasicText(
                    text = liveProgress.title.ifEmpty { label },
                    style = PhoneType.TileLiveTitle.copy(color = contentColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (liveProgress.statusText.isNotEmpty()) {
                    BasicText(
                        text = liveProgress.statusText,
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val frac = liveProgress.progress
            if (frac != null) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(contentColor.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0.05f, 1f)).background(contentColor))
                }
            }
        }
        StandardTileBottomLabel(label, contentColor, visible = true)
        return
    }

    val count = notifications.size
    val canFlip = !isSmall && count > 0 && !hideBody && badgeStyle == NotificationBadgeStyle.COUNT_AND_FLIP
    val tick = rememberOrganicTileTick(tileSeed, enabled = canFlip && allowLive, basePeriodMs = flipPeriodMs)
    var manualFlipToggle by remember(tileSeed) { mutableIntStateOf(0) }
    val showBack = canFlip && ((if (allowLive) tick else 0) + manualFlipToggle) % 2 == 1
    val activeNotif = if (notifications.isNotEmpty()) notifications[(tick / 2) % notifications.size] else null

    val frontFace: @Composable BoxScope.() -> Unit = {
        val glyphBmp = icon?.monochromeGlyph
        if (iconStyle == TileIconStyle.AUTO_GLYPH && glyphBmp != null) {
            val baseGlyph = when {
                isSmall -> 28f
                colSpan >= 4 && rowSpan >= 4 -> 78f
                else -> 46f
            }
            Image(
                bitmap = glyphBmp,
                contentDescription = label,
                colorFilter = ColorFilter.tint(contentColor),
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = if (isSmall || !showLabel) 0.dp else (-4).dp)
                    .size((baseGlyph * iconScale).dp),
            )
        } else if (icon != null) {
            val baseArt = when {
                isSmall -> 32f
                colSpan >= 4 && rowSpan >= 4 -> 88f
                else -> 54f
            }
            Image(
                bitmap = icon.fullIcon,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = if (isSmall || !showLabel) 0.dp else (-4).dp)
                    .size((baseArt * iconScale).dp),
            )
        }

        if (isWorkProfile) {
            BasicText(
                text = "💼",
                style = PhoneType.Caption.copy(color = contentColor),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 5.dp, top = 4.dp),
            )
        } else if (canFlip && !editMode) {
            BasicText(
                text = "↻",
                style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .clickable {
                        graph.sounds.play(UiSound.FOCUS)
                        manualFlipToggle++
                    }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
            )
        }

        if (count > 0 && badgeStyle != NotificationBadgeStyle.OFF) {
            if (badgeStyle == NotificationBadgeStyle.DOT_ONLY) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                        .size(if (isSmall) 7.dp else 10.dp)
                        .clip(CircleShape)
                        .background(contentColor),
                )
            } else {
                val badgeText = if (count > 99) "99+" else count.toString()
                BasicText(
                    text = badgeText,
                    style = (if (isSmall) PhoneType.TileBadgeSmall else PhoneType.TileBadgeLarge).copy(color = contentColor),
                    modifier = Modifier
                        .align(if (isSmall) Alignment.BottomEnd else Alignment.TopEnd)
                        .padding(end = if (isSmall) 4.dp else 8.dp, top = 6.dp, bottom = 3.dp),
                )
            }
        }
        StandardTileBottomLabel(label, contentColor, visible = showLabel)
    }

    if (!canFlip || activeNotif == null) {
        frontFace()
    } else {
        FlipTileFaces(
            showBack = showBack,
            front = frontFace,
            back = {
                var copiedOtp by remember(activeNotif.key) { mutableStateOf(false) }
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 10.dp, end = 28.dp, top = 8.dp, bottom = 24.dp),
                ) {
                    if (activeNotif.title.isNotEmpty()) {
                        BasicText(
                            text = activeNotif.title,
                            style = PhoneType.TileLiveTitle.copy(color = contentColor),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (activeNotif.text.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        BasicText(
                            text = activeNotif.text,
                            style = PhoneType.TileLiveBody.copy(color = contentColor.copy(alpha = 0.88f)),
                            maxLines = if (activeNotif.otpCode != null || activeNotif.actions.isNotEmpty()) 1 else if (rowSpan >= 4) 5 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!editMode) {
                        val otp = activeNotif.otpCode
                        if (otp != null) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .border(1.dp, contentColor.copy(alpha = 0.85f))
                                    .background(contentColor.copy(alpha = 0.14f))
                                    .clickable {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        val clip = ClipData.newPlainText("Code", otp).apply {
                                            description.extras = PersistableBundle().apply {
                                                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                            }
                                        }
                                        cm?.setPrimaryClip(clip)
                                        graph.sounds.play(UiSound.SELECT)
                                        copiedOtp = true
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                BasicText(
                                    text = if (copiedOtp) "copied" else "copy $otp",
                                    style = PhoneType.Caption.copy(color = contentColor),
                                    maxLines = 1,
                                )
                            }
                        } else if (activeNotif.actions.isNotEmpty() || activeNotif.clearable) {
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                val maxActs = if (colSpan >= 4) 2 else 1
                                for (act in activeNotif.actions.take(maxActs)) {
                                    Box(
                                        Modifier
                                            .border(1.dp, contentColor.copy(alpha = 0.72f))
                                            .clickable {
                                                graph.sounds.play(UiSound.SELECT)
                                                if (act.hasRemoteInput && onOpenShutter != null) {
                                                    onOpenShutter()
                                                } else {
                                                    CoreNotificationMapper.triggerAction(
                                                        context,
                                                        graph.notifHub,
                                                        activeNotif.key,
                                                        act.index,
                                                    )
                                                }
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        BasicText(
                                            text = act.title.lowercase().take(10),
                                            style = PhoneType.Caption.copy(color = contentColor),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (activeNotif.clearable && (colSpan >= 4 || activeNotif.actions.isEmpty())) {
                                    Box(
                                        Modifier
                                            .border(1.dp, contentColor.copy(alpha = 0.55f))
                                            .clickable {
                                                graph.sounds.play(UiSound.BACK)
                                                graph.notifHub.cancel(activeNotif.key)
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        BasicText(
                                            text = "read",
                                            style = PhoneType.Caption.copy(color = contentColor),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (!editMode) {
                    BasicText(
                        text = "↻",
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clickable {
                                graph.sounds.play(UiSound.FOCUS)
                                manualFlipToggle++
                            }
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                    )
                }
                StandardTileBottomLabel(label, contentColor, visible = true)
            },
        )
    }
}

// --- 2. Split-Screen App Pair Tile ---------------------------------------------------------------------------------

@Composable
private fun BoxScope.AppPairTileContent(
    pair: TileKind.AppPair,
    colSpan: Int,
    rowSpan: Int,
    iconPx: Int,
    contentColor: Color,
    iconPackKey: String,
) {
    val graph = LocalPhoneGraph.current
    val isSmall = colSpan == 1 && rowSpan == 1
    var icon1 by remember(pair.primaryKey, iconPx, iconPackKey) { mutableStateOf(graph.icons.peek(pair.primaryKey, iconPx)) }
    var icon2 by remember(pair.secondaryKey, iconPx, iconPackKey) { mutableStateOf(graph.icons.peek(pair.secondaryKey, iconPx)) }
    LaunchedEffect(pair.primaryKey, pair.secondaryKey, iconPx, iconPackKey) {
        if (icon1 == null) icon1 = graph.icons.load(pair.primaryKey, iconPx)
        if (icon2 == null) icon2 = graph.icons.load(pair.secondaryKey, iconPx)
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = if (isSmall) 6.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PairSlotGlyph(icon1, contentColor, Modifier.weight(1f).fillMaxHeight())
        Box(Modifier.width(1.dp).fillMaxHeight(0.65f).background(contentColor.copy(alpha = 0.42f)))
        PairSlotGlyph(icon2, contentColor, Modifier.weight(1f).fillMaxHeight())
    }
    StandardTileBottomLabel(pair.label, contentColor, visible = !isSmall)
}

@Composable
private fun PairSlotGlyph(icon: ResolvedAppIcon?, tint: Color, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val mono = icon?.monochromeGlyph
        if (mono != null) {
            Image(
                bitmap = mono,
                contentDescription = null,
                colorFilter = ColorFilter.tint(tint),
                modifier = Modifier.fillMaxSize(0.65f),
            )
        } else if (icon != null) {
            Image(
                bitmap = icon.fullIcon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(0.72f),
            )
        }
    }
}

// --- 3. WP 8.1 Inline Live Folder Tile -----------------------------------------------------------------------------

@Composable
private fun BoxScope.LiveFolderTileContent(
    folder: TileKind.LiveFolder,
    colSpan: Int,
    rowSpan: Int,
    contentColor: Color,
    cutout: Boolean,
    live: Boolean,
    tileSeed: String,
) {
    val graph = LocalPhoneGraph.current
    val isSmall = colSpan == 1 && rowSpan == 1
    val gridCols = if (colSpan >= 4) 4 else 2
    val gridRows = 2
    val slots = gridCols * gridRows
    val tick = rememberOrganicTileTick(tileSeed, enabled = live && folder.children.size > slots, basePeriodMs = 3_800L)
    val startOffset = if (folder.children.size > slots) tick % folder.children.size else 0

    Column(
        Modifier
            .fillMaxSize()
            .padding(
                start = 6.dp,
                end = 6.dp,
                top = 6.dp,
                bottom = if (isSmall) 6.dp else 24.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (r in 0 until gridRows) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for (c in 0 until gridCols) {
                    val idx = r * gridCols + c
                    val child = if (idx < folder.children.size) {
                        folder.children[(startOffset + idx) % folder.children.size]
                    } else {
                        null
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .background(
                                if (child != null) {
                                    if (cutout) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.18f)
                                } else {
                                    Color.Transparent
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (child != null) {
                            MiniFolderAppGlyph(child.appKey, tint = contentColor, iconLoader = graph.icons)
                        }
                    }
                }
            }
        }
    }
    StandardTileBottomLabel(folder.name, contentColor, visible = !isSmall)
}

@Composable
private fun MiniFolderAppGlyph(
    appKey: AppKey,
    tint: Color,
    iconLoader: app.metro.core.apps.MonochromeIconLoader,
) {
    var icon by remember(appKey) { mutableStateOf(iconLoader.peek(appKey, 64)) }
    LaunchedEffect(appKey) { if (icon == null) icon = iconLoader.load(appKey, 64) }
    val resolved = icon ?: return
    val mono = resolved.monochromeGlyph
    if (mono != null) {
        Image(
            bitmap = mono,
            contentDescription = null,
            colorFilter = ColorFilter.tint(tint),
            modifier = Modifier.fillMaxSize(0.62f),
        )
    } else {
        Image(
            bitmap = resolved.fullIcon,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(0.76f),
        )
    }
}

// --- 4. People Hub Mosaic Live Tile (zero per-frame composition reads) ---------------------------------------------

@Composable
private fun BoxScope.PeopleHubTileContent(
    colSpan: Int,
    rowSpan: Int,
    contacts: List<ContactTileAvatar>,
    showPhotos: Boolean,
    contentColor: Color,
    tileTextColor: TileTextColor,
    live: Boolean,
    tileSeed: String,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    if (isSmall) {
        MetroGlyphIcon(MetroGlyph.PEOPLE, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(26.dp))
        return
    }

    val mCols = when {
        colSpan >= 4 && rowSpan >= 4 -> 4
        colSpan >= 4 -> 6
        else -> 3
    }
    val mRows = if (rowSpan >= 4) 4 else 3
    val cellCount = mCols * mRows
    val tick = rememberOrganicTileTick(tileSeed, enabled = live, basePeriodMs = 2_300L)
    val activeFlipCell = if (live) (tick * 5 + 1) % cellCount else -1

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        for (r in 0 until mRows) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                for (c in 0 until mCols) {
                    val cellIdx = r * mCols + c
                    val flipAngleState = animateFloatAsState(
                        targetValue = if (cellIdx == activeFlipCell && tick % 2 == 1) 180f else 0f,
                        animationSpec = tween(480, easing = MetroEasings.MetroDecelerate),
                        label = "peopleCell",
                    )
                    val contact = if (contacts.isNotEmpty() && (cellIdx + tick) % 3 != 0) {
                        contacts[(cellIdx + tick / 2) % contacts.size]
                    } else {
                        null
                    }
                    val shadeAlpha = when ((cellIdx * 7 + r) % 4) {
                        0 -> 0.28f
                        1 -> 0.14f
                        2 -> 0.38f
                        else -> 0.06f
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationX = flipAngleState.value
                                cameraDistance = 10f * density
                            }
                            .background(Color.Black.copy(alpha = shadeAlpha)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = if (flipAngleState.value < 90f) 1f else 0f },
                            contentAlignment = Alignment.Center,
                        ) {
                            val photo = if (showPhotos) contact?.photo else null
                            if (photo != null && contact != null) {
                                Image(
                                    bitmap = photo,
                                    contentDescription = contact.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else if (contact != null) {
                                BasicText(
                                    text = contact.initials,
                                    style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                                )
                            } else if (cellIdx == mCols * (mRows / 2) + mCols / 2 && contacts.isEmpty()) {
                                MetroGlyphIcon(MetroGlyph.PEOPLE, tint = contentColor.copy(alpha = 0.85f), modifier = Modifier.fillMaxSize(0.62f))
                            }
                        }
                    }
                }
            }
        }
    }

    val labelColor = resolveTileContentColor(tileTextColor, Color.White)
    val scrimEnd = if (tileTextColor == TileTextColor.BLACK) Color.White.copy(alpha = 0.68f) else Color.Black.copy(alpha = 0.52f)
    Box(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, scrimEnd)))
            .padding(top = 12.dp),
    ) {
        StandardTileBottomLabel("People".eraCase(LocalHeaderEra.current), labelColor, visible = true)
    }
}

// --- 5. Photos Ken Burns + Peek Slide Live Tile (LRU-cached, lifecycle-gated) --------------------------------------

@Composable
private fun BoxScope.PhotosLiveTileContent(
    colSpan: Int,
    rowSpan: Int,
    photos: List<Capture>,
    contentColor: Color,
    tileTextColor: TileTextColor,
    live: Boolean,
    tileSeed: String,
) {
    val context = LocalContext.current
    val graph = LocalPhoneGraph.current
    val isSmall = colSpan == 1 && rowSpan == 1
    if (isSmall) {
        MetroGlyphIcon(MetroGlyph.PHOTOS, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(26.dp))
        return
    }

    val tick = rememberOrganicTileTick(tileSeed, enabled = live && photos.size > 1, basePeriodMs = 5_000L)
    var slotABmp by remember { mutableStateOf<ImageBitmap?>(null) }
    var slotBBmp by remember { mutableStateOf<ImageBitmap?>(null) }
    val showB = live && photos.size > 1 && (tick % 2 == 1)

    LaunchedEffect(photos, tick) {
        if (photos.isEmpty()) {
            slotABmp = null
            slotBBmp = null
            return@LaunchedEffect
        }
        suspend fun loadCached(c: Capture): ImageBitmap? {
            graph.photoThumbCache.get(c.uri)?.let { return it }
            val loaded = CoreMediaStore.loadThumbnail(context, c.uri, 512, 512) ?: return null
            graph.photoThumbCache.put(c.uri, loaded)
            return loaded
        }
        val curIdx = tick % photos.size
        val nextIdx = (tick + 1) % photos.size
        if (tick == 0 || slotABmp == null) {
            slotABmp = loadCached(photos[curIdx])
            slotBBmp = if (photos.size > 1) loadCached(photos[nextIdx]) else slotABmp
        } else if (showB) {
            // B is sliding in; update A only after slide finishes so A doesn't jump mid-slide!
            slotBBmp = loadCached(photos[curIdx])
            delay(PhoneMotion.LivePeekSlideMs + 80L)
            slotABmp = loadCached(photos[nextIdx])
        } else {
            slotABmp = loadCached(photos[curIdx])
            delay(PhoneMotion.LivePeekSlideMs + 80L)
            slotBBmp = loadCached(photos[nextIdx])
        }
    }

    val bmpA = slotABmp
    if (bmpA == null) {
        MetroGlyphIcon(MetroGlyph.PHOTOS, tint = contentColor, modifier = Modifier.align(Alignment.Center).offset(y = (-4).dp).size(44.dp))
        StandardTileBottomLabel("Photos".eraCase(LocalHeaderEra.current), contentColor, visible = true)
        return
    }

    // Only run Ken Burns infinite transition when tile is actually live & visible on screen!
    // Read `.value` strictly inside `graphicsLayer` so the tile NEVER recomposes at 60–120 FPS!
    val kenBurnsScaleState = if (live) {
        val infinite = rememberInfiniteTransition(label = "photosKenBurns")
        infinite.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(tween(7_000, easing = LinearEasing), RepeatMode.Reverse),
            label = "kbScale",
        )
    } else {
        null
    }

    PeekSlideFaces(
        showBack = showB,
        front = {
            Image(
                bitmap = bmpA,
                contentDescription = "Photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = kenBurnsScaleState?.value ?: 1f
                        scaleX = s
                        scaleY = s
                    },
            )
        },
        back = {
            val bmpB = slotBBmp ?: bmpA
            Image(
                bitmap = bmpB,
                contentDescription = "Photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = kenBurnsScaleState?.value ?: 1f
                        scaleX = s
                        scaleY = s
                    },
            )
        },
    )

    val labelColor = resolveTileContentColor(tileTextColor, Color.White)
    val scrimEnd = if (tileTextColor == TileTextColor.BLACK) Color.White.copy(alpha = 0.72f) else Color.Black.copy(alpha = 0.58f)
    Box(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, scrimEnd)))
            .padding(top = 14.dp),
    ) {
        StandardTileBottomLabel("Photos".eraCase(LocalHeaderEra.current), labelColor, visible = true)
    }
}

// --- 6. Music Marquee Live Tile (lifecycle & playing gated, graphicsLayer drift) ----------------------------------

@Composable
private fun BoxScope.MusicLiveTileContent(
    colSpan: Int,
    rowSpan: Int,
    nowPlaying: NowPlaying?,
    showAlbumArt: Boolean,
    marqueeEnabled: Boolean,
    contentColor: Color,
    tileTextColor: TileTextColor,
    live: Boolean,
    editMode: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    val density = LocalDensity.current
    if (isSmall || nowPlaying == null) {
        MetroGlyphIcon(
            MetroGlyph.MUSIC,
            tint = contentColor,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = if (isSmall) 0.dp else (-4).dp)
                .size(if (isSmall) 26.dp else 44.dp),
        )
        StandardTileBottomLabel("Music".eraCase(era), contentColor, visible = !isSmall)
        return
    }

    val renderArt = showAlbumArt && nowPlaying.art != null
    if (renderArt) {
        val scrimBase = if (tileTextColor == TileTextColor.BLACK) Color.White else Color.Black
        Image(
            bitmap = nowPlaying.art!!,
            contentDescription = nowPlaying.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to scrimBase.copy(alpha = 0.34f),
                        0.55f to scrimBase.copy(alpha = 0.50f),
                        1f to scrimBase.copy(alpha = 0.74f),
                    ),
                ),
        )
    }

    val fg = if (renderArt) resolveTileContentColor(tileTextColor, Color.White) else contentColor
    if (marqueeEnabled) {
        val artistUpper = nowPlaying.artist.ifEmpty { nowPlaying.appLabel }.eraCase(era)
        val driftRangePx = with(density) { 96.dp.toPx() }
        val driftStartPx = with(density) { 8.dp.toPx() }

        val driftPxState = if (live && nowPlaying.playing) {
            val infinite = rememberInfiniteTransition(label = "musicArtistDrift")
            infinite.animateFloat(
                initialValue = driftStartPx,
                targetValue = -driftRangePx,
                animationSpec = infiniteRepeatable(tween(11_000, easing = LinearEasing), RepeatMode.Reverse),
                label = "musicMarqueeX",
            )
        } else {
            null
        }

        BasicText(
            text = "$artistUpper   $artistUpper",
            style = PhoneType.MusicMarquee.copy(color = fg.copy(alpha = 0.22f)),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.TopStart)
                .graphicsLayer {
                    translationX = driftPxState?.value ?: driftStartPx
                    translationY = 4f
                },
        )
    }

    Column(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, bottom = if (colSpan >= 4) 8.dp else 24.dp),
    ) {
        BasicText(
            text = nowPlaying.title,
            style = PhoneType.TileLiveTitle.copy(color = fg),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (nowPlaying.artist.isNotEmpty()) {
            BasicText(
                text = nowPlaying.artist,
                style = PhoneType.TileLiveBody.copy(color = fg.copy(alpha = 0.82f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (colSpan >= 4 && !editMode) {
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .border(1.5.dp, fg.copy(alpha = 0.85f), CircleShape)
                        .clickable(onClick = onPrevious),
                    contentAlignment = Alignment.Center,
                ) {
                    MetroGlyphIcon(MetroGlyph.PREV, tint = fg, modifier = Modifier.size(14.dp))
                }
                Box(
                    Modifier
                        .size(28.dp)
                        .border(1.5.dp, fg.copy(alpha = 0.85f), CircleShape)
                        .clickable(onClick = onPlayPause),
                    contentAlignment = Alignment.Center,
                ) {
                    MetroGlyphIcon(
                        glyph = if (nowPlaying.playing) MetroGlyph.PAUSE else MetroGlyph.PLAY,
                        tint = fg,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Box(
                    Modifier
                        .size(28.dp)
                        .border(1.5.dp, fg.copy(alpha = 0.85f), CircleShape)
                        .clickable(onClick = onNext),
                    contentAlignment = Alignment.Center,
                ) {
                    MetroGlyphIcon(MetroGlyph.NEXT, tint = fg, modifier = Modifier.size(14.dp))
                }
            }
        }
    }

    if (colSpan >= 4) {
        BasicText(
            text = "Music".eraCase(era),
            style = PhoneType.TileLabel.copy(color = fg.copy(alpha = 0.82f)),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 10.dp),
        )
    } else {
        StandardTileBottomLabel("Music".eraCase(era), fg, visible = true)
    }
}

// --- 7. Calendar & Weather Live Tiles ------------------------------------------------------------------------------

@Composable
private fun BoxScope.CalendarLiveTileContent(
    colSpan: Int,
    rowSpan: Int,
    clock: ClockBatterySnapshot,
    agenda: List<CalendarAgendaItem>,
    hasPermission: Boolean,
    contentColor: Color,
    live: Boolean,
    tileSeed: String,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    if (isSmall) {
        BasicText(
            text = clock.dayOfMonth,
            style = PhoneType.JumpHeader.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
        return
    }

    if (colSpan >= 4) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                BasicText(
                    text = clock.dayOfWeek.eraCase(era),
                    style = PhoneType.TileLiveBody.copy(color = contentColor.copy(alpha = 0.85f)),
                    maxLines = 1,
                )
                BasicText(
                    text = clock.dayOfMonth,
                    style = PhoneType.TileHeroNumeral.copy(color = contentColor),
                    maxLines = 1,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (agenda.isNotEmpty()) {
                    val maxEvents = if (rowSpan >= 4) 3 else 2
                    for (ev in agenda.take(maxEvents)) {
                        BasicText(
                            text = ev.title,
                            style = PhoneType.TileLiveTitle.copy(color = contentColor),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sub = if (ev.location.isNotEmpty()) "${ev.timeLabel} · ${ev.location}" else ev.timeLabel
                        BasicText(
                            text = sub,
                            style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.80f)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    BasicText(
                        text = if (hasPermission) "no upcoming events" else "tap to open calendar",
                        style = PhoneType.TileLiveBody.copy(color = contentColor.copy(alpha = 0.80f)),
                    )
                    BasicText(
                        text = clock.monthText.eraCase(era),
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.65f)),
                    )
                }
            }
        }
        StandardTileBottomLabel("Calendar".eraCase(era), contentColor, visible = true)
    } else {
        val tick = rememberOrganicTileTick(tileSeed, enabled = live && agenda.isNotEmpty())
        FlipTileFaces(
            showBack = live && agenda.isNotEmpty() && tick % 2 == 1,
            front = {
                Column(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 10.dp), horizontalAlignment = Alignment.End) {
                    BasicText(
                        text = clock.dayOfWeek.take(3).eraCase(era),
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                    )
                    BasicText(
                        text = clock.dayOfMonth,
                        style = PhoneType.TileHeroNumeral.copy(color = contentColor),
                    )
                }
                StandardTileBottomLabel("Calendar".eraCase(era), contentColor, visible = true)
            },
            back = {
                val ev = agenda.first()
                Column(Modifier.fillMaxSize().padding(10.dp)) {
                    BasicText(
                        text = ev.title,
                        style = PhoneType.TileLiveTitle.copy(color = contentColor),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    BasicText(
                        text = ev.timeLabel,
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                        maxLines = 1,
                    )
                }
                StandardTileBottomLabel("Calendar".eraCase(era), contentColor, visible = true)
            },
        )
    }
}

@Composable
private fun BoxScope.WeatherLiveTileContent(
    colSpan: Int,
    rowSpan: Int,
    weather: WeatherSnapshot?,
    hour24: Int,
    allowAmbientBackdrop: Boolean,
    editMode: Boolean,
    fallbackCity: String,
    contentColor: Color,
    tileTextColor: TileTextColor,
    live: Boolean,
    tileSeed: String,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    val graph = LocalPhoneGraph.current
    if (weather == null) {
        WeatherConditionIcon(
            condition = app.metro.phone.data.WeatherCondition.PARTLY_CLOUDY,
            tint = contentColor,
            modifier = Modifier.align(Alignment.Center).offset(y = if (isSmall) 0.dp else (-4).dp).size(if (isSmall) 26.dp else 44.dp),
        )
        StandardTileBottomLabel(fallbackCity.eraCase(era), contentColor, visible = !isSmall)
        return
    }

    if (isSmall) {
        BasicText(
            text = "${weather.tempDegrees}°",
            style = PhoneType.TileBadgeSmall.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
        return
    }

    // Reactive 2026 ambient weather mood backdrop (strictly honors Cutout, Translucent, Glass, Dark Card, & custom accents)
    if (allowAmbientBackdrop) {
        val isNight = hour24 >= 20 || hour24 < 6
        val (topTint, bottomTint) = when (weather.condition) {
            app.metro.phone.data.WeatherCondition.CLEAR -> if (isNight) Color(0xFF0E1B3A) to Color(0xFF1F3360) else Color(0xFF1A6AC8) to Color(0xFF3992E6)
            app.metro.phone.data.WeatherCondition.PARTLY_CLOUDY -> if (isNight) Color(0xFF18253C) to Color(0xFF283C59) else Color(0xFF2B6EA6) to Color(0xFF4B89B8)
            app.metro.phone.data.WeatherCondition.CLOUDY, app.metro.phone.data.WeatherCondition.FOG -> Color(0xFF374552) to Color(0xFF526270)
            app.metro.phone.data.WeatherCondition.RAIN -> Color(0xFF1E3347) to Color(0xFF2E4B63)
            app.metro.phone.data.WeatherCondition.STORM -> Color(0xFF1A2233) to Color(0xFF2F3852)
            app.metro.phone.data.WeatherCondition.SNOW -> Color(0xFF3A5F7D) to Color(0xFF5E88A8)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(topTint, bottomTint))),
        )
        if (tileTextColor == TileTextColor.BLACK) {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.45f)))
        }
    }
    val fg = if (allowAmbientBackdrop) resolveTileContentColor(tileTextColor, Color.White) else contentColor

    val tick = rememberOrganicTileTick(tileSeed, enabled = live, basePeriodMs = 6_000L)
    var manualFlipStep by remember(tileSeed) { mutableIntStateOf(0) }
    FlipTileFaces(
        showBack = ((if (live) tick else 0) + manualFlipStep) % 2 == 1,
        front = {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 24.dp, top = 12.dp, bottom = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    text = "${weather.tempDegrees}°",
                    style = PhoneType.TileHeroNumeral.copy(color = fg),
                    maxLines = 1,
                )
                WeatherConditionIcon(
                    condition = weather.condition,
                    tint = fg,
                    modifier = Modifier.size(if (colSpan >= 4) 46.dp else 30.dp),
                )
            }
            if (colSpan >= 4) {
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 28.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        text = weather.city.eraCase(era),
                        style = PhoneType.TileLabel.copy(color = fg),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    BasicText(
                        text = "${weather.condition.label} · ${weather.highDegrees}°/${weather.lowDegrees}°",
                        style = PhoneType.Caption.copy(color = fg.copy(alpha = 0.85f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                StandardTileBottomLabel(weather.city.eraCase(era), fg, visible = true)
            }
            if (!editMode) {
                BasicText(
                    text = "↻",
                    style = PhoneType.Caption.copy(color = fg.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clickable {
                            graph.sounds.play(UiSound.FOCUS)
                            manualFlipStep++
                        }
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                )
            }
        },
        back = {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 28.dp, top = 10.dp, bottom = 24.dp),
            ) {
                BasicText(
                    text = weather.condition.label.eraCase(era),
                    style = PhoneType.TileLiveTitle.copy(color = fg),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    text = "today ${weather.highDegrees}° / ${weather.lowDegrees}°",
                    style = PhoneType.TileLiveBody.copy(color = fg.copy(alpha = 0.88f)),
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                BasicText(
                    text = "tomorrow ${weather.tomorrowHigh}° · ${weather.tomorrowCondition.label}",
                    style = PhoneType.Caption.copy(color = fg.copy(alpha = 0.78f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!editMode) {
                BasicText(
                    text = "↻",
                    style = PhoneType.Caption.copy(color = fg.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clickable {
                            graph.sounds.play(UiSound.FOCUS)
                            manualFlipStep++
                        }
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                )
            }
            StandardTileBottomLabel(weather.city.eraCase(era), fg, visible = true)
        },
    )
}

// --- 8. Clock/Battery/Buds, Screen Time, Focus, 2026 Local AI & Quick Actions -------------------------------------

@Composable
private fun BoxScope.ClockBatteryTileContent(
    colSpan: Int,
    rowSpan: Int,
    clock: ClockBatterySnapshot,
    audioRoute: String?,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    if (isSmall) {
        BasicText(
            text = "${clock.batteryPercent}%",
            style = PhoneType.Caption.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 24.dp),
    ) {
        BasicText(
            text = clock.timeText,
            style = (if (colSpan >= 4) PhoneType.TileHeroNumeral else PhoneType.TileBadgeLarge).copy(color = contentColor),
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        BasicText(
            text = if (audioRoute != null) "🎧 $audioRoute" else clock.dateText.eraCase(era),
            style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val batLabel = if (clock.charging) "⚡ ${clock.batteryPercent}%" else "${clock.batteryPercent}% battery"
    StandardTileBottomLabel(batLabel, contentColor, visible = true)
}

@Composable
private fun BoxScope.ScreenTimeTileContent(
    colSpan: Int,
    rowSpan: Int,
    snapshot: ScreenTimeSnapshot?,
    hasAccess: Boolean,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    if (isSmall) {
        MetroGlyphIcon(MetroGlyph.SCREEN_TIME, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(26.dp))
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            text = snapshot?.formattedTotal ?: if (hasAccess) "0m" else "—",
            style = (if (colSpan >= 4) PhoneType.TileHeroNumeral else PhoneType.TileBadgeLarge).copy(color = contentColor),
            maxLines = 1,
        )
        if (!hasAccess) {
            BasicText(
                text = "tap for usage access",
                style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.82f)),
                maxLines = 1,
            )
        } else if (snapshot != null && snapshot.topApps.isNotEmpty() && colSpan >= 4) {
            val topLine = snapshot.topApps.joinToString(" · ") { "${it.first} ${it.second}" }
            BasicText(
                text = topLine,
                style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    StandardTileBottomLabel("Screen time".eraCase(era), contentColor, visible = true)
}

@Composable
private fun BoxScope.FocusToggleTileContent(
    colSpan: Int,
    rowSpan: Int,
    activeFocus: FocusProfile,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    if (isSmall) {
        BasicText(
            text = activeFocus.label.take(1).uppercase(),
            style = PhoneType.TileBadgeSmall.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 24.dp),
    ) {
        BasicText(
            text = activeFocus.label.eraCase(era),
            style = PhoneType.FolderTitle.copy(color = contentColor),
            maxLines = 1,
        )
        BasicText(
            text = when (activeFocus) {
                FocusProfile.DEFAULT -> "all tiles active"
                FocusProfile.WORK -> "work focus on"
                FocusProfile.QUIET_NIGHT -> "oled quiet mode"
            },
            style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.82f)),
            maxLines = 1,
        )
    }
    StandardTileBottomLabel("Focus".eraCase(era), contentColor, visible = true)
}

@Composable
private fun BoxScope.DailyBriefingTileContent(
    colSpan: Int,
    rowSpan: Int,
    digest: DailyBriefingDigest?,
    locked: Boolean,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    if (isSmall || locked) {
        MetroGlyphIcon(MetroGlyph.ASSISTANT, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(if (isSmall) 26.dp else 36.dp))
        if (!isSmall) {
            StandardTileBottomLabel("Locked briefing".eraCase(era), contentColor, visible = true)
        }
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BasicText(
            text = digest?.headline ?: "tap to refresh brief",
            style = PhoneType.TileLiveTitle.copy(color = contentColor),
            maxLines = if (colSpan >= 4) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            text = digest?.detail ?: "100% on-device summary",
            style = PhoneType.TileLiveBody.copy(color = contentColor.copy(alpha = 0.85f)),
            maxLines = if (rowSpan >= 4) 4 else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if ((digest?.badgeCount ?: 0) > 0) {
        BasicText(
            text = digest!!.badgeCount.coerceAtMost(99).toString(),
            style = PhoneType.TileBadgeSmall.copy(color = contentColor),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 8.dp),
        )
    }
    StandardTileBottomLabel("Daily briefing".eraCase(era), contentColor, visible = true)
}

@Composable
private fun BoxScope.ContextualNextUpTileContent(
    colSpan: Int,
    rowSpan: Int,
    recommendation: NextUpRecommendation?,
    locked: Boolean,
    contentColor: Color,
    iconPackKey: String,
) {
    val graph = LocalPhoneGraph.current
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    if (locked) {
        MetroGlyphIcon(MetroGlyph.ASSISTANT, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(if (isSmall) 26.dp else 36.dp))
        if (!isSmall) StandardTileBottomLabel("Locked next up".eraCase(era), contentColor, visible = true)
        return
    }
    val key = recommendation?.primaryKey
    var icon by remember(key, iconPackKey) { mutableStateOf(key?.let { graph.icons.peek(it, 96) }) }
    LaunchedEffect(key, iconPackKey) {
        if (key != null && icon == null) icon = graph.icons.load(key, 96)
    }

    if (isSmall) {
        val mono = icon?.monochromeGlyph
        if (mono != null) {
            Image(
                bitmap = mono,
                contentDescription = recommendation?.title,
                colorFilter = ColorFilter.tint(contentColor),
                modifier = Modifier.align(Alignment.Center).size(26.dp),
            )
        } else {
            MetroGlyphIcon(MetroGlyph.ASSISTANT, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(26.dp))
        }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            text = (recommendation?.reasonTag ?: "next up").eraCase(era),
            style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.80f)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val mono = icon?.monochromeGlyph
            if (mono != null) {
                Image(
                    bitmap = mono,
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(contentColor),
                    modifier = Modifier.size(30.dp),
                )
            } else {
                MetroGlyphIcon(MetroGlyph.ASSISTANT, tint = contentColor, modifier = Modifier.size(28.dp))
            }
            BasicText(
                text = recommendation?.title ?: "Ready",
                style = PhoneType.TileLiveTitle.copy(color = contentColor),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    StandardTileBottomLabel("Next up".eraCase(era), contentColor, visible = true)
}

@Composable
private fun BoxScope.QuickActionTileContent(
    action: QuickActionType,
    colSpan: Int,
    rowSpan: Int,
    torchOn: Boolean,
    brightness: Float,
    notifCount: Int,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val era = LocalHeaderEra.current
    MetroGlyphIcon(
        glyph = action.glyph(torchOn = torchOn),
        tint = contentColor,
        modifier = Modifier
            .align(Alignment.Center)
            .offset(y = if (isSmall) 0.dp else (-4).dp)
            .size(if (isSmall) 25.dp else 40.dp),
    )
    if (action == QuickActionType.NOTIFICATIONS && notifCount > 0) {
        BasicText(
            text = notifCount.coerceAtMost(99).toString(),
            style = (if (isSmall) PhoneType.Caption else PhoneType.TileBadgeSmall).copy(color = contentColor),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 6.dp),
        )
    } else if (action == QuickActionType.BRIGHTNESS && !isSmall) {
        BasicText(
            text = "${(brightness * 100).roundToInt()}%",
            style = PhoneType.Caption.copy(color = contentColor),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 8.dp),
        )
    }
    val label = when {
        action == QuickActionType.TORCH && torchOn -> "Flashlight · on"
        else -> action.label
    }
    StandardTileBottomLabel(label.eraCase(era), contentColor, visible = !isSmall)
}

@Composable
private fun BoxScope.InstallPlaceholderTileContent(
    placeholder: TileKind.InstallPlaceholder,
    colSpan: Int,
    rowSpan: Int,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    BasicText(
        text = "↓",
        style = (if (isSmall) PhoneType.JumpHeader else PhoneType.TileHeroNumeral).copy(color = contentColor.copy(alpha = 0.85f)),
        modifier = Modifier.align(Alignment.Center).offset(y = if (isSmall) 0.dp else (-6).dp),
    )
    StandardTileBottomLabel("install · ${placeholder.label}", contentColor.copy(alpha = 0.9f), visible = !isSmall)
}

// --- 9. Embedded Sharp Android AppWidget Tile (Lock-masked, Leak-free, Edit-Safe) ----------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BoxScope.WidgetLiveTileContent(
    widgetId: Int,
    label: String,
    hasProviderInfo: Boolean,
    widthDp: Dp,
    heightDp: Dp,
    editMode: Boolean,
    locked: Boolean,
    monochrome: Boolean,
    contentColor: Color,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val activityContext = LocalContext.current

    if (locked) {
        Column(
            Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MetroGlyphIcon(MetroGlyph.WIDGET, tint = contentColor.copy(alpha = 0.85f), modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(6.dp))
            BasicText("locked widget", style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)))
        }
        StandardTileBottomLabel(label, contentColor, visible = true)
        return
    }

    if (!hasProviderInfo) {
        MetroGlyphIcon(MetroGlyph.WIDGET, tint = contentColor, modifier = Modifier.align(Alignment.Center).size(40.dp))
        StandardTileBottomLabel("$label (unavailable)", contentColor, visible = true)
        return
    }

    val wInt = widthDp.value.roundToInt().coerceAtLeast(120)
    val hInt = heightDp.value.roundToInt().coerceAtLeast(100)
    val monoPaint = remember {
        Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
    }

    AndroidView(
        factory = { ctx ->
            graph.widgets.createView(activityContext, widgetId) ?: android.widget.FrameLayout(ctx)
        },
        update = { view ->
            if (view is MetroWidgetHostView) {
                view.onMetroLongPress = onLongPress
                val sizeTag = "$wInt:$hInt"
                if (view.tag != sizeTag) {
                    view.tag = sizeTag
                    runCatching {
                        view.updateAppWidgetSize(Bundle.EMPTY, listOf(SizeF(wInt.toFloat(), hInt.toFloat())))
                    }
                }
            }
            val desiredLayer = if (monochrome) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
            if (view.layerType != desiredLayer) {
                view.setLayerType(desiredLayer, if (monochrome) monoPaint else null)
            }
        },
        onRelease = { view ->
            if (view is MetroWidgetHostView) view.onMetroLongPress = null
        },
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
    )

    if (editMode) {
        // Actively intercept taps/long-presses in Edit Mode so touches select the tile instead of hitting AndroidView!
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f))
                .combinedClickable(onClick = onTap, onLongClick = onLongPress),
        )
    }
}

@Composable
private fun BoxScope.WebBookmarkTileContent(
    title: String,
    url: String,
    showLabel: Boolean,
    colSpan: Int,
    rowSpan: Int,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val host = remember(url) {
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
    }
    if (isSmall) {
        BasicText(
            text = (title.firstOrNull() ?: 'W').uppercase(),
            style = PhoneType.JumpGridCell.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
    } else {
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, end = 10.dp, top = 10.dp),
        ) {
            BasicText(
                text = "WEB",
                style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.72f)),
            )
            BasicText(
                text = host,
                style = PhoneType.TileLiveTitle.copy(color = contentColor),
                maxLines = if (colSpan >= 4) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StandardTileBottomLabel(title, contentColor, visible = showLabel)
    }
}

@Composable
private fun BoxScope.DirectContactTileContent(
    name: String,
    phoneNumber: String,
    showLabel: Boolean,
    colSpan: Int,
    rowSpan: Int,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val initials = remember(name) {
        name.trim().split(' ').filter { it.isNotEmpty() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifEmpty { "C" }
    }
    if (isSmall) {
        BasicText(
            text = initials,
            style = PhoneType.AppListRow.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
    } else {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                text = initials,
                style = PhoneType.FolderTitle.copy(color = contentColor),
            )
            if (colSpan >= 4) {
                BasicText(
                    text = phoneNumber,
                    style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.8f)),
                    maxLines = 1,
                )
            }
        }
        StandardTileBottomLabel(name, contentColor, visible = showLabel)
    }
}

@Composable
private fun BoxScope.AppShortcutTileContent(
    label: String,
    icon: ResolvedAppIcon?,
    iconScale: Float,
    showLabel: Boolean,
    colSpan: Int,
    rowSpan: Int,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    val glyph = icon?.monochromeGlyph
    if (glyph != null) {
        val sz = (if (isSmall) 26f else 42f) * iconScale
        Image(
            bitmap = glyph,
            contentDescription = label,
            colorFilter = ColorFilter.tint(contentColor),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = if (isSmall || !showLabel) 0.dp else (-5).dp)
                .size(sz.dp),
        )
    } else if (icon != null) {
        val sz = (if (isSmall) 30f else 46f) * iconScale
        Image(
            bitmap = icon.fullIcon,
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = if (isSmall || !showLabel) 0.dp else (-5).dp)
                .size(sz.dp),
        )
    }
    BasicText(
        text = "⚡",
        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
        modifier = Modifier.align(Alignment.TopStart).padding(start = 6.dp, top = 4.dp),
    )
    StandardTileBottomLabel(label, contentColor, visible = showLabel)
}

@Composable
private fun BoxScope.SectionHeaderTileContent(
    title: String,
    accentColor: Color,
    textColor: Color,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Bottom,
    ) {
        BasicText(
            text = title,
            style = PhoneType.Pivot10.copy(color = textColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(accentColor),
        )
    }
}

@Composable
private fun BoxScope.SwitchToHandheldTileContent(
    label: String,
    showLabel: Boolean,
    controllerConnected: Boolean,
    colSpan: Int,
    rowSpan: Int,
    contentColor: Color,
) {
    val isSmall = colSpan == 1 && rowSpan == 1
    if (colSpan >= 4 && !isSmall) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetroGlyphIcon(MetroGlyph.GAMEPAD, tint = contentColor, modifier = Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(
                    text = "Handheld Dashboard",
                    style = PhoneType.TileLiveTitle.copy(color = contentColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    text = if (controllerConnected) "Controller ready · tap to switch" else "Switch to handheld dashboard",
                    style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        MetroGlyphIcon(
            MetroGlyph.GAMEPAD,
            tint = contentColor,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = if (isSmall || !showLabel) 0.dp else (-5).dp)
                .size(if (isSmall) 26.dp else 44.dp),
        )
        if (controllerConnected && !isSmall) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 7.dp, end = 7.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(contentColor),
            )
        }
    }
    StandardTileBottomLabel(label, contentColor, visible = showLabel)
}

@Composable
private fun BoxScope.LiveActivityTileContent(
    colSpan: Int,
    rowSpan: Int,
    liveProgressByPkg: Map<String, LiveProgressNotification>,
    lockedPkgs: Set<String>,
    privateSpaceSerials: Set<Long>,
    locked: Boolean,
    contentColor: Color,
    showLabel: Boolean,
    customLabel: String?,
) {
    val era = LocalHeaderEra.current
    val isSmall = colSpan == 1 && rowSpan == 1
    val label = customLabel ?: "Live activity".eraCase(era)
    val safeActivities = remember(liveProgressByPkg, lockedPkgs, privateSpaceSerials, locked) {
        if (locked) emptyList()
        else liveProgressByPkg.values
            .filter {
                it.packageName !in lockedPkgs &&
                    it.userSerial !in privateSpaceSerials &&
                    !app.metro.phone.data.BriefingEngine.isSensitivePackage(it.packageName)
            }
            .sortedByDescending { it.postTime }
    }
    val active = safeActivities.firstOrNull()

    if (locked) {
        MetroGlyphIcon(
            MetroGlyph.PULSE,
            tint = contentColor,
            modifier = Modifier.align(Alignment.Center).offset(y = if (isSmall) 0.dp else (-6).dp).size(if (isSmall) 24.dp else 40.dp),
        )
        StandardTileBottomLabel(label, contentColor, visible = !isSmall && showLabel)
        return
    }

    if (active == null) {
        if (colSpan >= 4 && !isSmall) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(start = 14.dp, end = 24.dp, top = 10.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetroGlyphIcon(MetroGlyph.PULSE, tint = contentColor.copy(alpha = 0.85f), modifier = Modifier.size(36.dp))
                Column(Modifier.weight(1f)) {
                    BasicText(
                        text = "No live activities",
                        style = PhoneType.TileLiveTitle.copy(color = contentColor),
                        maxLines = 1,
                    )
                    BasicText(
                        text = "Rides, timers & deliveries appear here",
                        style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.78f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            MetroGlyphIcon(
                MetroGlyph.PULSE,
                tint = contentColor.copy(alpha = 0.88f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = if (isSmall || !showLabel) 0.dp else (-5).dp)
                    .size(if (isSmall) 24.dp else 40.dp),
            )
        }
        StandardTileBottomLabel(label, contentColor, visible = showLabel)
        return
    }

    if (isSmall) {
        val pct = active.progress?.let { "${(it * 100f).roundToInt()}%" } ?: "LIVE"
        BasicText(
            text = pct,
            style = PhoneType.TileBadgeSmall.copy(color = contentColor),
            modifier = Modifier.align(Alignment.Center),
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(contentColor))
                BasicText(
                    text = active.title.ifEmpty { "Live update" },
                    style = PhoneType.TileLiveTitle.copy(color = contentColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (safeActivities.size > 1) {
                BasicText(
                    text = "+${safeActivities.size - 1}",
                    style = PhoneType.Caption.copy(color = contentColor.copy(alpha = 0.85f)),
                )
            }
        }
        if (active.statusText.isNotEmpty()) {
            BasicText(
                text = active.statusText,
                style = PhoneType.TileLiveBody.copy(color = contentColor.copy(alpha = 0.88f)),
                maxLines = if (rowSpan >= 4) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val frac = active.progress
        if (frac != null) {
            Box(Modifier.fillMaxWidth().height(4.dp).background(contentColor.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0.05f, 1f)).background(contentColor))
            }
        }
    }
    StandardTileBottomLabel(label, contentColor, visible = showLabel)
}
