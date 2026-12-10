package app.metro.phone.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.os.SystemClock
import android.provider.ContactsContract
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import app.metro.core.apps.ResolvedAppIcon
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.AppShortcutItem
import app.metro.core.model.Capture
import app.metro.core.model.LiveProgressNotification
import app.metro.core.model.MetroNotification
import app.metro.core.model.NowPlaying
import app.metro.core.model.UiSound
import app.metro.core.system.ClockBatterySnapshot
import app.metro.core.system.CoreNotificationMapper
import app.metro.core.ui.MetroEasings
import app.metro.core.ui.MetroPalette
import app.metro.core.ui.contentOnSurface
import app.metro.core.ui.resolveTileContentColor
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.data.AiAvailabilityState
import app.metro.phone.data.BriefingEngine
import app.metro.phone.data.CalendarAgendaItem
import app.metro.phone.data.ContactTileAvatar
import app.metro.phone.data.ContextualNextUpEngine
import app.metro.phone.data.DailyBriefingDigest
import app.metro.phone.data.NextUpRecommendation
import app.metro.phone.data.NextUpTarget
import app.metro.phone.data.ScreenTimeSnapshot
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.data.WeatherSnapshot
import app.metro.phone.model.FolderChild
import app.metro.phone.model.GridPacker
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.QuickActionType
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.StartTile
import app.metro.phone.model.TileIconStyle
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.system.PhoneNotificationListener
import app.metro.phone.ui.components.MetroActionButton
import app.metro.phone.ui.components.MetroGlyph
import app.metro.phone.ui.components.MetroGlyphIcon
import app.metro.phone.ui.components.MetroHairlineDivider
import app.metro.phone.ui.components.MetroSegmentedControl
import app.metro.phone.ui.components.MetroSettingsCard
import app.metro.phone.ui.components.MetroSliderRow
import app.metro.phone.ui.components.MetroToggleSwitch
import app.metro.phone.ui.components.wpCutoutTileBackground
import app.metro.phone.ui.motion.LocalTurnstile
import app.metro.phone.ui.motion.metroTilt
import app.metro.phone.ui.motion.turnstileFeatherItem
import app.metro.phone.ui.theme.EmptySpaceDoubleTap
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.PhoneMotion
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.SwipeDownGesture
import app.metro.phone.ui.theme.TileFocusTag
import app.metro.phone.ui.theme.UnfoldedLayoutMode
import app.metro.phone.ui.theme.WallpaperStyle
import app.metro.phone.ui.theme.eraCase
import app.metro.phone.ui.tiles.MetroStartTileView
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * **Pure Transparent Native Status Bar Bleed**: zero murky top gradient! Start tiles sit cleanly below the native
 * Android status bar at rest and bleed **sharply** right behind the transparent status bar to `y = 0` as you scroll.
 * Shows only a razor-clean Focus/Audio pill below `statusTopInset` when active.
 */
@Composable
fun MetroNativeStatusBarBleedBand(
    audioRoute: String?,
    activeFocus: FocusProfile,
    forceDarkBackdrop: Boolean,
    editMode: Boolean,
    onExpandShade: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    val tightTopInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding().coerceAtLeast(16.dp)
    val hasSubStrip = activeFocus != FocusProfile.DEFAULT || audioRoute != null
    val fgSub = if (forceDarkBackdrop || activeFocus == FocusProfile.QUIET_NIGHT) Color.White.copy(alpha = 0.85f) else scheme.textSecondary

    if (!hasSubStrip) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = tightTopInset, start = 14.dp, end = 14.dp)
            .then(
                if (!editMode) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onExpandShade,
                    )
                } else {
                    Modifier
                },
            ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (activeFocus != FocusProfile.DEFAULT) {
            BasicText(
                text = "${activeFocus.label.uppercase()} FOCUS",
                style = PhoneType.Caption.copy(color = scheme.accent),
            )
        }
        if (audioRoute != null) {
            BasicText(
                text = "🎧 $audioRoute",
                style = PhoneType.Caption.copy(color = fgSub),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun StartScreen(
    posture: ScreenPosture,
    columns: Int,
    prefs: PhonePrefs,
    activeFocus: FocusProfile,
    scrollState: ScrollState,
    overlayOpen: Boolean,
    dismissModalsNonce: Int = 0,
    onModalOpenChanged: (Boolean) -> Unit = {},
    onSwitchToHandheld: (() -> Unit)? = null,
    controllerConnected: Boolean = false,
    controllerBannerText: String? = null,
    onAcceptControllerBanner: (() -> Unit)? = null,
    onDismissControllerBanner: (() -> Unit)? = null,
    editMode: Boolean,
    selectedEditTileId: String?,
    expandedFolderId: String?,
    onEnterEditMode: (String) -> Unit,
    onExitEditMode: () -> Unit,
    onSelectEditTile: (String?) -> Unit,
    onToggleFolder: (String?) -> Unit,
    onOpenAllApps: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAddSheet: () -> Unit,
    onOpenSettings: (Int) -> Unit,
    onPickTileImage: (String) -> Unit,
    onLaunchSystemKind: (TileKind) -> Unit,
    onOpenFullHubApp: (TileKind) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val scope = rememberCoroutineScope()

    val rawTiles by graph.layouts.tilesFor(posture).collectAsState()
    val aiState by graph.aiRuntime.state.collectAsState()
    val aiReady = prefs.aiFeaturesEnabled && aiState.isInferenceReady
    val tiles = remember(
        rawTiles,
        activeFocus,
        aiReady,
        prefs.aiDailyBriefing,
        prefs.aiNextUpTile,
        prefs.aiAssistantHandoff,
    ) {
        StartLayoutStore.filterVisibleTiles(
            tiles = rawTiles,
            activeFocus = activeFocus,
            aiEnabled = aiReady,
            briefingEnabled = prefs.aiDailyBriefing,
            nextUpEnabled = prefs.aiNextUpTile,
            assistantEnabled = prefs.aiAssistantHandoff,
        )
    }

    val apps by graph.catalog.apps.collectAsState()
    val appsByKey = remember(apps) { apps.associateBy { it.key } }
    val notifs by graph.notifications.collectAsState()
    val notifsByPkg by graph.notificationsByPackage.collectAsState()
    val liveProgressByPkg by graph.liveProgressByPackage.collectAsState()
    val clockSnap by graph.clockBattery.snapshot.collectAsState()
    val torchOn by graph.actions.torchOn.collectAsState()
    val audioRoute by graph.actions.audioRoute.collectAsState()
    val nowPlaying by graph.nowPlayingState.collectAsState()
    val calendarItems by graph.calendar.upcoming.collectAsState()
    val weatherSnap by graph.weather.weather.collectAsState()
    val contacts by graph.people.contacts.collectAsState()
    val photos by graph.recentPhotos.collectAsState(initial = emptyList())
    val screenTime by graph.screenTime.snapshot.collectAsState()
    val lockedAppKeys by graph.lockedAppKeys.collectAsState()
    val lockedPackages by graph.lockedPackages.collectAsState()
    val privateSpaceSerials by graph.privateSpaceSerials.collectAsState()
    val unlockedFolders by graph.biometrics.unlockedFolders.collectAsState()

    val calNow = remember(clockSnap.timeText) { Calendar.getInstance() }
    val hour24 = calNow.get(Calendar.HOUR_OF_DAY)
    val isWeekend = calNow.get(Calendar.DAY_OF_WEEK).let { it == Calendar.SATURDAY || it == Calendar.SUNDAY }

    val briefingDigest by graph.aiBriefing.collectAsState()
    val launchHistoryVer by graph.launchHistory.version.collectAsState()
    LaunchedEffect(
        aiReady,
        prefs.aiDailyBriefing,
        prefs.hideNotificationBody,
        notifs,
        calendarItems,
        weatherSnap,
        lockedPackages,
        hour24,
    ) {
        graph.refreshAiBriefingIfNeeded(hour24)
    }
    val launchScores = remember(hour24, isWeekend, launchHistoryVer) {
        graph.launchHistory.scoresFor(hour24, isWeekend)
    }
    val nextUp = remember(
        prefs.aiFeaturesEnabled,
        prefs.aiNextUpTile,
        aiReady,
        hour24,
        isWeekend,
        posture,
        audioRoute,
        nowPlaying,
        apps,
        rawTiles,
        lockedPackages,
        launchScores,
    ) {
        ContextualNextUpEngine.resolve(
            prefs = prefs,
            hour24 = hour24,
            isWeekend = isWeekend,
            posture = posture,
            audioRoute = audioRoute,
            nowPlaying = nowPlaying,
            apps = apps,
            tiles = rawTiles,
            lockedPackages = lockedPackages,
            launchScores = launchScores,
            aiReady = aiReady,
        )
    }

    var customizingTileId by remember { mutableStateOf<String?>(null) }
    var addAppsTargetFolderId by remember { mutableStateOf<String?>(null) }
    var expandedShutterId by remember { mutableStateOf<String?>(null) }
    var quickMenuOpen by remember { mutableStateOf(false) }
    var backdropToast by remember { mutableStateOf<String?>(null) }
    var backdropToastNonce by remember { mutableIntStateOf(0) }
    val canUndo by graph.layouts.canUndo.collectAsState()

    LaunchedEffect(backdropToastNonce) {
        if (backdropToastNonce > 0) {
            delay(1_800L)
            backdropToast = null
        }
    }
    LaunchedEffect(selectedEditTileId, editMode) {
        backdropToast = null
    }

    fun cycleSelectedTileBackdrop(tileId: String, direction: Int) {
        val target = rawTiles.firstOrNull { it.id == tileId } ?: return
        val doCycle = {
            scope.launch {
                val label = graph.layouts.cycleTileBackdropStyle(
                    posture = posture,
                    tileId = tileId,
                    direction = direction,
                    themeAccentArgb = scheme.accent.toArgb(),
                )
                if (label != null) {
                    graph.sounds.play(UiSound.FOCUS)
                    if (prefs.hapticTilt) graph.haptics.gridSnap()
                    backdropToast = label
                    backdropToastNonce++
                }
            }
        }
        if (target.biometricLocked) {
            graph.biometrics.authenticate(context, "Style locked tile", onSuccess = { doCycle() })
        } else {
            doCycle()
        }
    }

    LaunchedEffect(dismissModalsNonce) {
        if (dismissModalsNonce > 0) {
            quickMenuOpen = false
            addAppsTargetFolderId = null
            expandedShutterId = null
        }
    }
    LaunchedEffect(quickMenuOpen || addAppsTargetFolderId != null || expandedShutterId != null) {
        onModalOpenChanged(quickMenuOpen || addAppsTargetFolderId != null || expandedShutterId != null)
    }
    DisposableEffect(Unit) {
        onDispose { onModalOpenChanged(false) }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_PAUSE || ev == Lifecycle.Event.ON_STOP) {
                expandedShutterId = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    BackHandler(enabled = !overlayOpen && (quickMenuOpen || addAppsTargetFolderId != null || expandedShutterId != null)) {
        graph.sounds.play(UiSound.BACK)
        when {
            addAppsTargetFolderId != null -> addAppsTargetFolderId = null
            quickMenuOpen -> quickMenuOpen = false
            expandedShutterId != null -> expandedShutterId = null
        }
    }

    // Clear tile customize drawer & shutter whenever Edit Mode, posture, folder, or visible tile set changes
    LaunchedEffect(editMode) {
        if (!editMode) customizingTileId = null else expandedShutterId = null
    }
    LaunchedEffect(expandedFolderId, posture, overlayOpen) {
        if (expandedFolderId != null || overlayOpen) expandedShutterId = null
    }
    LaunchedEffect(posture) {
        expandedShutterId = null
    }
    LaunchedEffect(tiles, expandedShutterId) {
        val sid = expandedShutterId
        if (sid != null && tiles.none { it.id == sid }) {
            expandedShutterId = null
        }
    }

    fun toggleShutterFor(tileId: String?) {
        if (tileId != null) {
            onToggleFolder(null)
            expandedShutterId = if (expandedShutterId == tileId) null else tileId
        } else {
            expandedShutterId = null
        }
    }

    // Automatically collapse any biometrically locked folder if BiometricGate re-locked it (screen off / onStop)
    LaunchedEffect(expandedFolderId, unlockedFolders, rawTiles) {
        val fid = expandedFolderId ?: return@LaunchedEffect
        val folderTile = rawTiles.firstOrNull { it.id == fid }
        if (folderTile == null || (folderTile.biometricLocked && fid !in unlockedFolders)) {
            onToggleFolder(null)
        }
    }

    val tightStatusTop = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding().coerceAtLeast(16.dp)
    val hasSubStrip = activeFocus != FocusProfile.DEFAULT || audioRoute != null
    val hasControllerBanner = controllerBannerText != null
    val showAiOfferBanner = !hasControllerBanner &&
        prefs.aiFeaturesEnabled &&
        (aiState is AiAvailabilityState.Tier2OfferRequired || aiState is AiAvailabilityState.Tier1Downloadable) &&
        !editMode
    // Zero artificial black slab below the camera cutout: tiles sit razor-tight under status/cutout at rest
    // and bleed sharply to y = 0 behind the transparent status bar as you scroll!
    val statusRestClearance = tightStatusTop + (if (hasSubStrip) 22.dp else 2.dp) + (if (hasControllerBanner || showAiOfferBanner) 52.dp else 0.dp)
    val navBottom = WindowInsets.navigationBars.union(WindowInsets.tappableElement).asPaddingValues().calculateBottomPadding()

    fun expandShade() {
        if (!graph.actions.expandStatusBarNotifications()) {
            graph.actions.expandStatusBarQuickSettings()
        }
    }

    fun triggerSwipeDownGesture() {
        when (prefs.swipeDownGesture) {
            SwipeDownGesture.EXPAND_SHADE -> expandShade()
            SwipeDownGesture.QUICK_SETTINGS -> {
                if (!graph.actions.expandStatusBarQuickSettings()) expandShade()
            }
            SwipeDownGesture.OPEN_SEARCH -> {
                graph.sounds.play(UiSound.PANE)
                onOpenSearch()
            }
            SwipeDownGesture.OPEN_BRIEFING -> {
                if (!aiReady || !prefs.aiDailyBriefing) return
                val openBriefing = {
                    graph.sounds.play(UiSound.SELECT)
                    onLaunchSystemKind(TileKind.DailyBriefing)
                }
                val allPostureTiles = graph.layouts.coverTiles.value + graph.layouts.innerTiles.value
                val briefingLocked = allPostureTiles.any { it.kind == TileKind.DailyBriefing && it.biometricLocked }
                if (briefingLocked) {
                    graph.biometrics.authenticate(context, "Unlock Daily Briefing", onSuccess = { openBriefing() })
                } else {
                    openBriefing()
                }
            }
            SwipeDownGesture.OFF -> Unit
        }
    }

    // Working swipe-down gesture using NestedScrollConnection (receives unconsumed overscroll at top!)
    val shadeSwipeEnabled by rememberUpdatedState(prefs.swipeDownGesture != SwipeDownGesture.OFF && !editMode && !overlayOpen)
    val latestSwipeDown by rememberUpdatedState(::triggerSwipeDownGesture)
    val shadeNestedScroll = remember(scrollState) {
        object : NestedScrollConnection {
            var pullDownPx = 0f
            var fired = false

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!shadeSwipeEnabled || source != NestedScrollSource.UserInput) return Offset.Zero
                if (scrollState.value == 0 && available.y > 0f && !fired) {
                    pullDownPx += available.y
                    if (pullDownPx > 120f) {
                        fired = true
                        latestSwipeDown()
                    }
                } else if (available.y < 0f || scrollState.value > 0) {
                    pullDownPx = 0f
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                pullDownPx = 0f
                fired = false
                return Velocity.Zero
            }
        }
    }

    val safeNotifsForHub = remember(notifs, lockedPackages, privateSpaceSerials) {
        notifs.filterNot { BriefingEngine.isSensitiveNotification(it, lockedPackages, privateSpaceSerials) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .nestedScroll(shadeNestedScroll)
            .pointerInput(prefs.doubleTapAction, editMode, expandedFolderId, activeFocus, overlayOpen) {
                if (overlayOpen) return@pointerInput
                if (editMode || expandedFolderId != null) {
                    // Instant tap-to-exit with ZERO 300ms double-tap delay when Edit Mode or a Folder is open!
                    detectTapGestures(
                        onTap = {
                            if (editMode) {
                                customizingTileId = null
                                onExitEditMode()
                            } else if (expandedFolderId != null) {
                                graph.biometrics.lockFolder(expandedFolderId)
                                onToggleFolder(null)
                            }
                        },
                    )
                } else {
                    detectTapGestures(
                        onLongPress = {
                            graph.sounds.play(UiSound.FLYOUT_OPEN)
                            quickMenuOpen = true
                        },
                        onDoubleTap = if (prefs.doubleTapAction != EmptySpaceDoubleTap.OFF) {
                            {
                                when (prefs.doubleTapAction) {
                                    EmptySpaceDoubleTap.TOGGLE_QUIET -> {
                                        graph.sounds.play(UiSound.SELECT)
                                        val next = if (activeFocus == FocusProfile.QUIET_NIGHT) FocusProfile.DEFAULT else FocusProfile.QUIET_NIGHT
                                        scope.launch { graph.settings.update { it.copy(focusProfile = next) } }
                                    }
                                    EmptySpaceDoubleTap.EXPAND_SHADE -> expandShade()
                                    EmptySpaceDoubleTap.OPEN_SEARCH -> {
                                        graph.sounds.play(UiSound.PANE)
                                        onOpenSearch()
                                    }
                                    EmptySpaceDoubleTap.OPEN_SETTINGS -> {
                                        graph.sounds.play(UiSound.SELECT)
                                        onOpenSettings(0)
                                    }
                                    EmptySpaceDoubleTap.OFF -> Unit
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            },
    ) {
        val horizontalSafeMod = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

        // 1. Main Scrolling Tile / Hub Surface (starts at y = 0 so tiles bleed smoothly behind native status bar!)
        if (posture == ScreenPosture.UNFOLDED_INNER) {
            when (prefs.unfoldedMode) {
                UnfoldedLayoutMode.DUAL_6_PLUS_6 -> {
                    val leftTiles = remember(tiles) { tiles.filter { it.foldGroup == 0 } }
                    val rightTiles = remember(tiles) { tiles.filter { it.foldGroup == 1 } }
                    Column(
                        Modifier
                            .fillMaxSize()
                            .then(horizontalSafeMod)
                            .verticalScroll(scrollState)
                            .padding(horizontal = 10.dp),
                    ) {
                        Spacer(Modifier.height(statusRestClearance))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            StartTileGridCanvas(
                                tiles = leftTiles,
                                columns = 6,
                                scopeFoldGroup = 0,
                                posture = posture,
                                prefs = prefs,
                                activeFocus = activeFocus,
                                scrollState = scrollState,
                                appsByKey = appsByKey,
                                notifsByPkg = notifsByPkg,
                                totalNotifCount = notifs.size,
                                liveProgressByPkg = liveProgressByPkg,
                                clockSnap = clockSnap,
                                torchOn = torchOn,
                                audioRoute = audioRoute,
                                nowPlaying = nowPlaying,
                                calendarItems = calendarItems,
                                weatherSnap = weatherSnap,
                                contacts = contacts,
                                photos = photos,
                                screenTime = screenTime,
                                briefingDigest = briefingDigest,
                                nextUp = nextUp,
                                overlayOpen = overlayOpen,
                                editMode = editMode,
                                selectedEditTileId = selectedEditTileId,
                                expandedFolderId = expandedFolderId,
                                expandedShutterId = expandedShutterId,
                                onEnterEditMode = onEnterEditMode,
                                onSelectEditTile = onSelectEditTile,
                                onToggleFolder = onToggleFolder,
                                onToggleShutter = ::toggleShutterFor,
                                onCustomizeTile = { tid ->
                                    expandedShutterId = null
                                    onEnterEditMode(tid)
                                    customizingTileId = tid
                                },
                                onAddAppsToFolder = { fid -> addAppsTargetFolderId = fid },
                                onSwipeCycleBackdrop = ::cycleSelectedTileBackdrop,
                                onLaunchSystemKind = onLaunchSystemKind,
                                onOpenFullHubApp = onOpenFullHubApp,
                                onSwitchToHandheld = onSwitchToHandheld,
                                controllerConnected = controllerConnected,
                                modifier = Modifier.weight(1f),
                            )
                            StartTileGridCanvas(
                                tiles = rightTiles,
                                columns = 6,
                                scopeFoldGroup = 1,
                                posture = posture,
                                prefs = prefs,
                                activeFocus = activeFocus,
                                scrollState = scrollState,
                                appsByKey = appsByKey,
                                notifsByPkg = notifsByPkg,
                                totalNotifCount = notifs.size,
                                liveProgressByPkg = liveProgressByPkg,
                                clockSnap = clockSnap,
                                torchOn = torchOn,
                                audioRoute = audioRoute,
                                nowPlaying = nowPlaying,
                                calendarItems = calendarItems,
                                weatherSnap = weatherSnap,
                                contacts = contacts,
                                photos = photos,
                                screenTime = screenTime,
                                briefingDigest = briefingDigest,
                                nextUp = nextUp,
                                overlayOpen = overlayOpen,
                                editMode = editMode,
                                selectedEditTileId = selectedEditTileId,
                                expandedFolderId = expandedFolderId,
                                expandedShutterId = expandedShutterId,
                                onEnterEditMode = onEnterEditMode,
                                onSelectEditTile = onSelectEditTile,
                                onToggleFolder = onToggleFolder,
                                onToggleShutter = ::toggleShutterFor,
                                onCustomizeTile = { tid ->
                                    expandedShutterId = null
                                    onEnterEditMode(tid)
                                    customizingTileId = tid
                                },
                                onAddAppsToFolder = { fid -> addAppsTargetFolderId = fid },
                                onSwipeCycleBackdrop = ::cycleSelectedTileBackdrop,
                                onLaunchSystemKind = onLaunchSystemKind,
                                onOpenFullHubApp = onOpenFullHubApp,
                                onSwitchToHandheld = onSwitchToHandheld,
                                controllerConnected = controllerConnected,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        StartBottomAllAppsFooter(prefs, editMode, navBottom, onOpenAllApps)
                    }
                }

                UnfoldedLayoutMode.SEAMLESS_12_COL_WALL -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .then(horizontalSafeMod)
                            .verticalScroll(scrollState)
                            .padding(horizontal = 8.dp),
                    ) {
                        Spacer(Modifier.height(statusRestClearance))
                        StartTileGridCanvas(
                            tiles = tiles,
                            columns = 12,
                            scopeFoldGroup = null,
                            posture = posture,
                            prefs = prefs,
                            activeFocus = activeFocus,
                            scrollState = scrollState,
                            appsByKey = appsByKey,
                            notifsByPkg = notifsByPkg,
                            totalNotifCount = notifs.size,
                            liveProgressByPkg = liveProgressByPkg,
                            clockSnap = clockSnap,
                            torchOn = torchOn,
                            audioRoute = audioRoute,
                            nowPlaying = nowPlaying,
                            calendarItems = calendarItems,
                            weatherSnap = weatherSnap,
                            contacts = contacts,
                            photos = photos,
                            screenTime = screenTime,
                            briefingDigest = briefingDigest,
                            nextUp = nextUp,
                            overlayOpen = overlayOpen,
                            editMode = editMode,
                            selectedEditTileId = selectedEditTileId,
                            expandedFolderId = expandedFolderId,
                            expandedShutterId = expandedShutterId,
                            onEnterEditMode = onEnterEditMode,
                            onSelectEditTile = onSelectEditTile,
                            onToggleFolder = onToggleFolder,
                            onToggleShutter = ::toggleShutterFor,
                            onCustomizeTile = { tid ->
                                expandedShutterId = null
                                onEnterEditMode(tid)
                                customizingTileId = tid
                            },
                            onAddAppsToFolder = { fid -> addAppsTargetFolderId = fid },
                            onSwipeCycleBackdrop = ::cycleSelectedTileBackdrop,
                            onLaunchSystemKind = onLaunchSystemKind,
                            onOpenFullHubApp = onOpenFullHubApp,
                            onSwitchToHandheld = onSwitchToHandheld,
                            controllerConnected = controllerConnected,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        StartBottomAllAppsFooter(prefs, editMode, navBottom, onOpenAllApps)
                    }
                }

                UnfoldedLayoutMode.START_PLUS_PANORAMA_HUB -> {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .then(horizontalSafeMod)
                            .padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(scrollState),
                        ) {
                            Spacer(Modifier.height(statusRestClearance))
                            StartTileGridCanvas(
                                tiles = tiles,
                                columns = 6,
                                scopeFoldGroup = null,
                                posture = posture,
                                prefs = prefs,
                                activeFocus = activeFocus,
                                scrollState = scrollState,
                                appsByKey = appsByKey,
                                notifsByPkg = notifsByPkg,
                                totalNotifCount = notifs.size,
                                liveProgressByPkg = liveProgressByPkg,
                                clockSnap = clockSnap,
                                torchOn = torchOn,
                                audioRoute = audioRoute,
                                nowPlaying = nowPlaying,
                                calendarItems = calendarItems,
                                weatherSnap = weatherSnap,
                                contacts = contacts,
                                photos = photos,
                                screenTime = screenTime,
                                briefingDigest = briefingDigest,
                                nextUp = nextUp,
                                overlayOpen = overlayOpen,
                                editMode = editMode,
                                selectedEditTileId = selectedEditTileId,
                                expandedFolderId = expandedFolderId,
                                expandedShutterId = expandedShutterId,
                                onEnterEditMode = onEnterEditMode,
                                onSelectEditTile = onSelectEditTile,
                                onToggleFolder = onToggleFolder,
                                onToggleShutter = ::toggleShutterFor,
                                onCustomizeTile = { tid ->
                                    expandedShutterId = null
                                    onEnterEditMode(tid)
                                    customizingTileId = tid
                                },
                                onAddAppsToFolder = { fid -> addAppsTargetFolderId = fid },
                                onSwipeCycleBackdrop = ::cycleSelectedTileBackdrop,
                                onLaunchSystemKind = onLaunchSystemKind,
                                onOpenFullHubApp = onOpenFullHubApp,
                                onSwitchToHandheld = onSwitchToHandheld,
                                controllerConnected = controllerConnected,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(navBottom + if (editMode) 110.dp else 24.dp))
                        }

                        MetroPanoramaHubPane(
                            prefs = prefs,
                            clockSnap = clockSnap,
                            weatherSnap = weatherSnap,
                            calendarItems = calendarItems,
                            notifications = safeNotifsForHub,
                            nowPlaying = nowPlaying,
                            topClearance = statusRestClearance,
                            bottomClearance = navBottom + if (editMode) 110.dp else 16.dp,
                            onOpenAllApps = onOpenAllApps,
                            onLaunchSystemKind = onLaunchSystemKind,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .then(horizontalSafeMod)
                    .verticalScroll(scrollState)
                    .padding(horizontal = prefs.startSidePaddingDp.dp),
            ) {
                Spacer(Modifier.height(statusRestClearance))
                StartTileGridCanvas(
                    tiles = tiles,
                    columns = columns,
                    scopeFoldGroup = null,
                    posture = posture,
                    prefs = prefs,
                    activeFocus = activeFocus,
                    scrollState = scrollState,
                    appsByKey = appsByKey,
                    notifsByPkg = notifsByPkg,
                    totalNotifCount = notifs.size,
                    liveProgressByPkg = liveProgressByPkg,
                    clockSnap = clockSnap,
                    torchOn = torchOn,
                    audioRoute = audioRoute,
                    nowPlaying = nowPlaying,
                    calendarItems = calendarItems,
                    weatherSnap = weatherSnap,
                    contacts = contacts,
                    photos = photos,
                    screenTime = screenTime,
                    briefingDigest = briefingDigest,
                    nextUp = nextUp,
                    overlayOpen = overlayOpen,
                    editMode = editMode,
                    selectedEditTileId = selectedEditTileId,
                    expandedFolderId = expandedFolderId,
                    expandedShutterId = expandedShutterId,
                    onEnterEditMode = onEnterEditMode,
                    onSelectEditTile = onSelectEditTile,
                    onToggleFolder = onToggleFolder,
                    onToggleShutter = ::toggleShutterFor,
                    onCustomizeTile = { tid ->
                        expandedShutterId = null
                        onEnterEditMode(tid)
                        customizingTileId = tid
                    },
                    onAddAppsToFolder = { fid -> addAppsTargetFolderId = fid },
                    onSwipeCycleBackdrop = ::cycleSelectedTileBackdrop,
                    onLaunchSystemKind = onLaunchSystemKind,
                    onOpenFullHubApp = onOpenFullHubApp,
                    onSwitchToHandheld = onSwitchToHandheld,
                    controllerConnected = controllerConnected,
                    modifier = Modifier.fillMaxWidth(),
                )
                StartBottomAllAppsFooter(prefs, editMode, navBottom, onOpenAllApps)
            }
        }

        // 2. Native Status Bar Feathered Bleed Band (no duplicate clock; non-clickable during Edit Mode)
        MetroNativeStatusBarBleedBand(
            audioRoute = audioRoute,
            activeFocus = activeFocus,
            forceDarkBackdrop = prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT ||
                prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER,
            editMode = editMode,
            onExpandShade = ::expandShade,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(15f),
        )

        // Optional Hybrid "Ask First" Controller Connected Banner
        if (controllerBannerText != null && !overlayOpen) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(20f)
                    .fillMaxWidth()
                    .padding(top = tightStatusTop + (if (hasSubStrip) 22.dp else 2.dp), start = 10.dp, end = 10.dp)
                    .background(scheme.accent)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = controllerBannerText,
                    style = PhoneType.Caption.copy(color = contentOnSurface(scheme.accent)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicText(
                        text = "open",
                        style = PhoneType.BodyBold.copy(color = contentOnSurface(scheme.accent)),
                        modifier = Modifier.clickable { onAcceptControllerBanner?.invoke() }.padding(horizontal = 4.dp),
                    )
                    BasicText(
                        text = "stay",
                        style = PhoneType.Caption.copy(color = contentOnSurface(scheme.accent).copy(alpha = 0.85f)),
                        modifier = Modifier.clickable { onDismissControllerBanner?.invoke() }.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        // Tier 1 Downloadable / Tier 2 On-Device AI Offer Banner (cutout-safe, 48dp accessible actions)
        if (showAiOfferBanner && !overlayOpen) {
            val isTier1Download = aiState is AiAvailabilityState.Tier1Downloadable
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(20f)
                    .fillMaxWidth()
                    .then(horizontalSafeMod)
                    .padding(top = tightStatusTop + (if (hasSubStrip) 22.dp else 2.dp), start = 10.dp, end = 10.dp)
                    .background(scheme.surface)
                    .border(1.5.dp, scheme.accent)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = if (isTier1Download) "Built-in AI ready to download" else "Download offline AI model?",
                    style = PhoneType.Caption.copy(color = scheme.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        text = if (isTier1Download) "get" else "options",
                        style = PhoneType.BodyBold.copy(color = scheme.accent),
                        modifier = Modifier
                            .clickable {
                                graph.sounds.play(UiSound.SELECT)
                                if (isTier1Download) graph.aiRuntime.startTier1Download() else onOpenSettings(2)
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                    BasicText(
                        text = "turn off",
                        style = PhoneType.Caption.copy(color = scheme.textSecondary),
                        modifier = Modifier
                            .clickable {
                                graph.sounds.play(UiSound.BACK)
                                scope.launch { graph.aiRuntime.declineTier2AndDisableAi() }
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                    )
                }
            }
        }

        // 3. WP 8.1 Bottom Edit App Bar + Per-Tile Inspector Drawer (blocks background tap pass-through!)
        val selectedTile = rawTiles.firstOrNull { it.id == selectedEditTileId }
        val editingTile = rawTiles.firstOrNull { it.id == customizingTileId }
        val foldersOnStart = remember(rawTiles) {
            rawTiles.filter { it.kind is TileKind.LiveFolder }
        }
        val wallpaperPalette = remember(prefs.wallpaperPaletteCsv) { prefs.wallpaperPalette() }
        AnimatedVisibility(
            visible = editMode,
            enter = fadeIn(tween(150)) + expandVertically(expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(130)) + shrinkVertically(shrinkTowards = Alignment.Bottom),
            modifier = Modifier.align(Alignment.BottomCenter).zIndex(30f),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(scheme.surface)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(bottom = navBottom),
            ) {
                if (editingTile != null) {
                    val dualCols = posture == ScreenPosture.UNFOLDED_INNER &&
                        prefs.unfoldedMode == UnfoldedLayoutMode.DUAL_6_PLUS_6
                    TileCustomizePanel(
                        tile = editingTile,
                        allowLarge = prefs.allowLargeTiles,
                        appsByKey = appsByKey,
                        foldersOnStart = foldersOnStart,
                        wallpaperPalette = wallpaperPalette,
                        posture = posture,
                        showFoldColumnSwitch = dualCols,
                        onSetSpan = { newSpan ->
                            graph.sounds.play(UiSound.SELECT)
                            scope.launch { graph.layouts.setSpan(posture, editingTile.id, newSpan) }
                        },
                        onSetCustomLabel = { lbl ->
                            scope.launch { graph.layouts.setCustomLabel(posture, editingTile.id, lbl) }
                        },
                        onToggleShowLabel = {
                            scope.launch { graph.layouts.toggleShowLabel(posture, editingTile.id) }
                        },
                        onSetCustomAlpha = { alpha ->
                            scope.launch { graph.layouts.setCustomAlpha(posture, editingTile.id, alpha) }
                        },
                        onSwitchFoldColumn = {
                            scope.launch { graph.layouts.toggleFoldGroup(editingTile.id) }
                        },
                        onPickAccent = { argb ->
                            scope.launch { graph.layouts.setTileAccent(posture, editingTile.id, argb) }
                        },
                        onToggleGlyph = {
                            scope.launch { graph.layouts.toggleIconStyle(posture, editingTile.id) }
                        },
                        onToggleLive = {
                            scope.launch { graph.layouts.toggleTileLive(posture, editingTile.id) }
                        },
                        onToggleBiometricLock = {
                            val doToggle = {
                                scope.launch { graph.layouts.toggleBiometricLock(posture, editingTile.id) }
                            }
                            if (editingTile.biometricLocked) {
                                graph.biometrics.authenticate(context, "Unlock tile settings", onSuccess = { doToggle() })
                            } else {
                                doToggle()
                            }
                        },
                        onCycleFocusTag = {
                            scope.launch { graph.layouts.cycleFocusTag(posture, editingTile.id) }
                        },
                        onToggleWidgetMonochrome = {
                            scope.launch { graph.layouts.toggleWidgetMonochrome(posture, editingTile.id) }
                        },
                        onWrapInFolder = {
                            scope.launch {
                                val fid = graph.layouts.wrapTileInFolder(posture, editingTile.id, "folder")
                                if (fid != null) {
                                    customizingTileId = null
                                    onSelectEditTile(fid)
                                    onToggleFolder(fid)
                                }
                            }
                        },
                        onMoveIntoFolder = { targetFolderId ->
                            val targetFolderTile = rawTiles.firstOrNull { it.id == targetFolderId }
                            val doMerge = {
                                scope.launch {
                                    val merged = graph.layouts.mergeIntoFolder(posture, editingTile.id, targetFolderId)
                                    if (merged != null) {
                                        customizingTileId = null
                                        onSelectEditTile(merged)
                                        if (targetFolderTile?.biometricLocked != true || graph.biometrics.isFolderUnlocked(merged)) {
                                            onToggleFolder(merged)
                                        }
                                    }
                                }
                            }
                            if (targetFolderTile?.biometricLocked == true || editingTile.biometricLocked) {
                                graph.biometrics.authenticate(context, "Modify locked folder", onSuccess = { doMerge() })
                            } else {
                                doMerge()
                            }
                        },
                        onAddAppsToFolder = {
                            customizingTileId = null
                            addAppsTargetFolderId = editingTile.id
                        },
                        onDissolveFolder = {
                            scope.launch {
                                if (expandedFolderId == editingTile.id) onToggleFolder(null)
                                graph.layouts.dissolveFolder(posture, editingTile.id)
                                customizingTileId = null
                            }
                        },
                        onDuplicateToOtherScreen = {
                            scope.launch {
                                if (graph.layouts.duplicateTileToOtherPosture(posture, editingTile.id)) {
                                    graph.sounds.play(UiSound.SELECT)
                                }
                            }
                        },
                        onPickTilePhoto = { onPickTileImage(editingTile.id) },
                        onClearTilePhoto = {
                            scope.launch {
                                graph.settings.deleteTileImage(editingTile.id)
                                graph.layouts.setTileImageVersion(posture, editingTile.id, clear = true)
                            }
                        },
                        onPinShortcutTile = { sc ->
                            scope.launch {
                                graph.layouts.pinTile(posture, TileKind.AppShortcut(sc.packageName, sc.shortcutId, sc.label), TileSpan.MEDIUM)
                                graph.sounds.play(UiSound.SELECT)
                            }
                        },
                        onClosePanel = { customizingTileId = null },
                    )
                } else {
                    MetroHairlineDivider()
                    if (selectedTile != null && selectedTile.kind !is TileKind.SectionHeader) {
                        val currentBackdropLabel = backdropToast ?: when (selectedTile.customAccentArgb) {
                            null -> "Wallpaper / Default"
                            StartTile.BRAND_COLOR_SENTINEL -> "App brand color"
                            StartTile.TRANSPARENT_GLASS_SENTINEL -> "Frosted glass"
                            StartTile.SURFACE_COLOR_SENTINEL -> "Dark card"
                            else -> "Solid accent"
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(
                                text = "◀",
                                style = PhoneType.BodyBold.copy(color = scheme.accent),
                                modifier = Modifier
                                    .clickable { cycleSelectedTileBackdrop(selectedTile.id, -1) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                            BasicText(
                                text = "Backdrop: $currentBackdropLabel · Flick tile or drag any tile",
                                style = PhoneType.Caption.copy(color = if (backdropToast != null) scheme.accent else scheme.textSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            )
                            BasicText(
                                text = "▶",
                                style = PhoneType.BodyBold.copy(color = scheme.accent),
                                modifier = Modifier
                                    .clickable { cycleSelectedTileBackdrop(selectedTile.id, 1) }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    } else {
                        BasicText(
                            text = "Drag any tile to move · Drop onto an app to make a folder",
                            style = PhoneType.Caption.copy(color = scheme.textMuted),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectedTile != null) {
                        EditBarButton(
                            glyph = MetroGlyph.CUSTOMIZE,
                            label = "customize",
                            onClick = {
                                val openInspector = {
                                    graph.sounds.play(UiSound.SELECT)
                                    customizingTileId = if (customizingTileId == selectedTile.id) null else selectedTile.id
                                }
                                if (selectedTile.biometricLocked) {
                                    graph.biometrics.authenticate(context, "Customize locked tile", onSuccess = { openInspector() })
                                } else {
                                    openInspector()
                                }
                            },
                        )
                    }
                    EditBarButton(
                        glyph = MetroGlyph.ADD,
                        label = "add tile",
                        onClick = {
                            graph.sounds.play(UiSound.SELECT)
                            onOpenAddSheet()
                        },
                    )
                    if (canUndo) {
                        EditBarButton(
                            glyph = MetroGlyph.UNDO,
                            label = "undo",
                            onClick = {
                                graph.sounds.play(UiSound.BACK)
                                scope.launch { graph.layouts.undoLastChange { wid -> graph.widgets.deleteId(wid) } }
                            },
                        )
                    } else {
                        EditBarButton(
                            glyph = MetroGlyph.FOLDER,
                            label = "folder",
                            onClick = {
                                graph.sounds.play(UiSound.SELECT)
                                scope.launch {
                                    val fid = graph.layouts.createFolderWithApps(posture, "folder", emptyList())
                                    onSelectEditTile(fid)
                                    addAppsTargetFolderId = fid
                                }
                            },
                        )
                    }
                    EditBarButton(
                        glyph = MetroGlyph.SETTINGS,
                        label = "settings",
                        onClick = {
                            graph.sounds.play(UiSound.SELECT)
                            onOpenSettings(0)
                        },
                    )
                    EditBarButton(
                        glyph = MetroGlyph.CLOSE,
                        label = "done",
                        onClick = {
                            graph.sounds.play(UiSound.BACK)
                            customizingTileId = null
                            onExitEditMode()
                        },
                    )
                }
            }
        }

        // 4. Inline Multi-Select App Picker Modal for Adding Apps Straight Into a Live Folder!
        val folderPickId = addAppsTargetFolderId
        if (folderPickId != null) {
            val targetTile = rawTiles.firstOrNull { it.id == folderPickId }
            val targetFolder = targetTile?.kind as? TileKind.LiveFolder
            if (targetFolder != null) {
                FolderAppPickerOverlay(
                    folderName = targetFolder.name,
                    existingKeys = targetFolder.children.mapTo(HashSet()) { it.appKey },
                    allApps = apps,
                    onConfirm = { pickedKeys ->
                        val hasLockedPick = pickedKeys.any { it in lockedAppKeys }
                        val doAdd = {
                            scope.launch {
                                graph.layouts.addAppsToFolder(posture, folderPickId, pickedKeys)
                                if (hasLockedPick && !targetTile.biometricLocked) {
                                    graph.layouts.toggleBiometricLock(posture, folderPickId)
                                }
                                graph.sounds.play(UiSound.SELECT)
                            }
                            addAppsTargetFolderId = null
                            if (!targetTile.biometricLocked || graph.biometrics.isFolderUnlocked(folderPickId)) {
                                onToggleFolder(folderPickId)
                            }
                        }
                        if (hasLockedPick || targetTile.biometricLocked) {
                            graph.biometrics.authenticate(context, "Update locked folder", onSuccess = { doAdd() })
                        } else {
                            doAdd()
                        }
                    },
                    onDismiss = { addAppsTargetFolderId = null },
                )
            } else {
                addAppsTargetFolderId = null
            }
        }

        // 5. Native WP 8.1 Bottom Command Bar on Empty-Space Long-Press (replaces Android popup modal!)
        AnimatedVisibility(
            visible = quickMenuOpen && !overlayOpen,
            enter = fadeIn(tween(140)) + expandVertically(expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(120)) + shrinkVertically(shrinkTowards = Alignment.Bottom),
            modifier = Modifier.fillMaxSize().zIndex(42f),
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { quickMenuOpen = false },
                        ),
                )
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(scheme.surface)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .padding(bottom = navBottom),
                ) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(scheme.accent))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EditBarButton(
                            glyph = MetroGlyph.RESIZE,
                            label = "edit start",
                            onClick = {
                                quickMenuOpen = false
                                val editable = rawTiles.firstOrNull { !it.biometricLocked }?.id
                                if (editable != null) onEnterEditMode(editable)
                            },
                        )
                        EditBarButton(
                            glyph = MetroGlyph.ADD,
                            label = "add tile",
                            onClick = {
                                quickMenuOpen = false
                                onOpenAddSheet()
                            },
                        )
                        EditBarButton(
                            glyph = MetroGlyph.CUSTOMIZE,
                            label = "wallpaper",
                            onClick = {
                                quickMenuOpen = false
                                onOpenSettings(0)
                            },
                        )
                        if (onSwitchToHandheld != null) {
                            EditBarButton(
                                glyph = MetroGlyph.GAMEPAD,
                                label = "handheld",
                                onClick = {
                                    quickMenuOpen = false
                                    onSwitchToHandheld()
                                },
                            )
                        }
                        EditBarButton(
                            glyph = MetroGlyph.SETTINGS,
                            label = "settings",
                            onClick = {
                                quickMenuOpen = false
                                onOpenSettings(2)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StartBottomAllAppsFooter(
    prefs: PhonePrefs,
    editMode: Boolean,
    navBottom: Dp,
    onOpenAllApps: () -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = navBottom + if (editMode) 110.dp else 24.dp, end = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clickable {
                    graph.sounds.play(UiSound.PANE)
                    onOpenAllApps()
                }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = "All apps".eraCase(prefs.headerEra),
                style = PhoneType.Body.copy(color = scheme.textSecondary),
            )
            Box(
                Modifier
                    .size(38.dp)
                    .border(2.dp, scheme.textPrimary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                MetroGlyphIcon(MetroGlyph.ARROW_RIGHT, tint = scheme.textPrimary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun StartTileGridCanvas(
    tiles: List<StartTile>,
    columns: Int,
    scopeFoldGroup: Int?,
    posture: ScreenPosture,
    prefs: PhonePrefs,
    activeFocus: FocusProfile,
    scrollState: ScrollState,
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
    briefingDigest: DailyBriefingDigest?,
    nextUp: NextUpRecommendation?,
    overlayOpen: Boolean,
    editMode: Boolean,
    selectedEditTileId: String?,
    expandedFolderId: String?,
    expandedShutterId: String?,
    onEnterEditMode: (String) -> Unit,
    onSelectEditTile: (String?) -> Unit,
    onToggleFolder: (String?) -> Unit,
    onToggleShutter: (String?) -> Unit,
    onCustomizeTile: (String) -> Unit,
    onAddAppsToFolder: (String) -> Unit,
    onSwipeCycleBackdrop: (String, Int) -> Unit,
    onLaunchSystemKind: (TileKind) -> Unit,
    onOpenFullHubApp: (TileKind) -> Unit,
    onSwitchToHandheld: (() -> Unit)? = null,
    controllerConnected: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val turnstile = LocalTurnstile.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val gapDp = prefs.tileGapDp.dp
    val lockedKeys by graph.lockedAppKeys.collectAsState()
    val lockedPkgs by graph.lockedPackages.collectAsState()

    val packed = remember(tiles, columns, prefs.allowLargeTiles, expandedFolderId, expandedShutterId) {
        GridPacker.pack(
            tiles = tiles,
            columns = columns,
            allowLarge = prefs.allowLargeTiles,
            expandedFolderId = expandedFolderId,
            expandedShutterId = expandedShutterId,
        )
    }

    BoxWithConstraints(modifier = modifier) {
        val scheme = LocalPhoneColors.current
        val unitDp = (maxWidth - gapDp * (packed.columns - 1)) / packed.columns
        val pitchDp = unitDp + gapDp
        val unitPx = with(density) { unitDp.toPx() }
        val pitchPx = with(density) { pitchDp.toPx() }
        val viewportHeightPx = scrollState.viewportSize.toFloat().coerceAtLeast(600f)

        fun visibleTopRow(): Int = if (pitchPx > 1f) (scrollState.value / pitchPx).toInt().coerceAtLeast(0) else 0

        val gridHeightDp = if (packed.totalRows <= 0) {
            160.dp
        } else {
            unitDp * packed.totalRows + gapDp * (packed.totalRows - 1)
        }

        var draggingTileId by remember { mutableStateOf<String?>(null) }
        var dragOffsetPx by remember { mutableStateOf(Offset.Zero) }
        var dragOriginPx by remember { mutableStateOf(Offset.Zero) }
        var dragSpan by remember { mutableStateOf(2 to 2) }
        var dragMovedBeyondTap by remember { mutableStateOf(false) }

        // Never leave stale drag state if Edit Mode exits mid-drag!
        LaunchedEffect(editMode) {
            if (!editMode) {
                draggingTileId = null
                dragOffsetPx = Offset.Zero
                dragMovedBeyondTap = false
            }
        }

        // Smooth 60fps edge auto-scroll whenever a tile is dragged near the top or bottom of Start!
        LaunchedEffect(draggingTileId) {
            if (draggingTileId == null) return@LaunchedEffect
            val edgeBandPx = with(density) { 104.dp.toPx() }
            val maxSpeedPx = with(density) { 14.dp.toPx() }
            while (isActive && draggingTileId != null) {
                val tileH = dragSpan.second * pitchPx
                val tileTopInView = dragOriginPx.y + dragOffsetPx.y - scrollState.value
                val tileBottomInView = tileTopInView + tileH
                val vpH = scrollState.viewportSize.toFloat().coerceAtLeast(viewportHeightPx)
                val scrollDelta = when {
                    tileTopInView < edgeBandPx && scrollState.value > 0 -> {
                        val intensity = ((edgeBandPx - tileTopInView) / edgeBandPx).coerceIn(0.2f, 1f)
                        -maxSpeedPx * intensity
                    }
                    tileBottomInView > vpH - edgeBandPx - with(density) { 80.dp.toPx() } && scrollState.value < scrollState.maxValue -> {
                        val threshold = vpH - edgeBandPx - with(density) { 80.dp.toPx() }
                        val intensity = ((tileBottomInView - threshold) / edgeBandPx).coerceIn(0.2f, 1f)
                        maxSpeedPx * intensity
                    }
                    else -> 0f
                }
                if (scrollDelta != 0f) {
                    val consumed = scrollState.scrollBy(scrollDelta)
                    if (consumed != 0f) {
                        dragOffsetPx += Offset(0f, consumed)
                        dragMovedBeyondTap = true
                    }
                }
                delay(16L)
            }
        }

        val latestPacked by rememberUpdatedState(packed)
        val latestUnitPx by rememberUpdatedState(unitPx)
        val latestPitchPx by rememberUpdatedState(pitchPx)
        val latestAllowLarge by rememberUpdatedState(prefs.allowLargeTiles)
        val latestHaptic by rememberUpdatedState(prefs.hapticTilt)
        val latestEditMode by rememberUpdatedState(editMode)
        val latestSelectedId by rememberUpdatedState(selectedEditTileId)

        // Compute live drop target preview (grid ghost slot or folder-merge target) while dragging!
        val activeDragPlaced = draggingTileId?.let { id -> packed.tiles.firstOrNull { it.tile.id == id } }
        val hoverFolderTarget = if (activeDragPlaced != null && dragMovedBeyondTap && activeDragPlaced.tile.kind is TileKind.App && !activeDragPlaced.tile.biometricLocked) {
            val dropCenterX = dragOriginPx.x + (activeDragPlaced.colSpan * unitPx) * 0.5f + dragOffsetPx.x
            val dropCenterY = dragOriginPx.y + (activeDragPlaced.rowSpan * unitPx) * 0.5f + dragOffsetPx.y
            packed.tiles.firstOrNull { other ->
                other.tile.id != activeDragPlaced.tile.id &&
                    !other.tile.biometricLocked &&
                    (other.tile.kind is TileKind.App || other.tile.kind is TileKind.LiveFolder) &&
                    run {
                        val ox = other.col * pitchPx + (other.colSpan * unitPx) * 0.5f
                        val oy = other.row * pitchPx + (other.rowSpan * unitPx) * 0.5f
                        hypot(dropCenterX - ox, dropCenterY - oy) < unitPx * 0.65f
                    }
            }
        } else {
            null
        }
        val hoverGridSlot = if (activeDragPlaced != null && dragMovedBeyondTap && hoverFolderTarget == null) {
            val maxCol = (packed.columns - activeDragPlaced.colSpan).coerceAtLeast(0)
            val c = ((dragOriginPx.x + dragOffsetPx.x) / pitchPx).roundToInt().coerceIn(0, maxCol)
            val r = ((dragOriginPx.y + dragOffsetPx.y) / pitchPx).roundToInt().coerceAtLeast(0)
            Triple(c, r, activeDragPlaced.colSpan to activeDragPlaced.rowSpan)
        } else {
            null
        }

        fun commitTileDrop(tile: StartTile, fallbackCol: Int, fallbackRow: Int, fallbackColSpan: Int, fallbackRowSpan: Int) {
            val moved = dragMovedBeyondTap
            val offsetSnapshot = dragOffsetPx
            val originSnapshot = dragOriginPx
            draggingTileId = null
            dragOffsetPx = Offset.Zero
            dragMovedBeyondTap = false
            if (!moved) return

            val pNow = latestPacked
            val me = pNow.tiles.firstOrNull { it.tile.id == tile.id }
            val uPx = latestUnitPx
            val pPx = latestPitchPx
            val baseX = originSnapshot.x
            val baseY = originSnapshot.y
            val myColSpan = me?.colSpan ?: fallbackColSpan
            val myRowSpan = me?.rowSpan ?: fallbackRowSpan
            val dropCenterX = baseX + (myColSpan * uPx) * 0.5f + offsetSnapshot.x
            val dropCenterY = baseY + (myRowSpan * uPx) * 0.5f + offsetSnapshot.y

            val folderTarget = if (tile.kind is TileKind.App && !tile.biometricLocked) {
                pNow.tiles.firstOrNull { other ->
                    other.tile.id != tile.id &&
                        !other.tile.biometricLocked &&
                        (other.tile.kind is TileKind.App || other.tile.kind is TileKind.LiveFolder) &&
                        run {
                            val ox = other.col * pPx + (other.colSpan * uPx) * 0.5f
                            val oy = other.row * pPx + (other.rowSpan * uPx) * 0.5f
                            hypot(dropCenterX - ox, dropCenterY - oy) < uPx * 0.65f
                        }
                }
            } else {
                null
            }

            val newCol = ((baseX + offsetSnapshot.x) / pPx).roundToInt().coerceAtLeast(0)
            val newRow = ((baseY + offsetSnapshot.y) / pPx).roundToInt().coerceAtLeast(0)

            scope.launch {
                if (latestHaptic) graph.haptics.gridSnap()
                if (folderTarget != null) {
                    val mergedId = graph.layouts.mergeIntoFolder(posture, tile.id, folderTarget.tile.id)
                    if (mergedId != null) {
                        graph.sounds.play(UiSound.FLYOUT_OPEN)
                        onSelectEditTile(mergedId)
                        onToggleFolder(mergedId)
                    }
                } else {
                    graph.sounds.play(UiSound.FOCUS)
                    graph.layouts.reorderByDrop(
                        posture = posture,
                        tileId = tile.id,
                        targetCol = newCol,
                        targetRow = newRow,
                        columns = pNow.columns,
                        allowLarge = latestAllowLarge,
                        scopeFoldGroup = scopeFoldGroup,
                    )
                }
            }
        }

        Box(Modifier.fillMaxWidth().height(gridHeightDp)) {
            // Live ghost destination outline when dragging a tile!
            if (hoverGridSlot != null) {
                val (gc, gr, spans) = hoverGridSlot
                val gw = unitDp * spans.first + gapDp * (spans.first - 1)
                val gh = unitDp * spans.second + gapDp * (spans.second - 1)
                Box(
                    Modifier
                        .offset { IntOffset((gc * pitchPx).roundToInt(), (gr * pitchPx).roundToInt()) }
                        .size(gw, gh)
                        .background(scheme.accent.copy(alpha = 0.16f))
                        .border(2.dp, scheme.accent)
                        .zIndex(5f),
                )
            }

            // Live folder-merge highlight ring when hovering one app over another app or folder!
            if (hoverFolderTarget != null) {
                val fw = unitDp * hoverFolderTarget.colSpan + gapDp * (hoverFolderTarget.colSpan - 1)
                val fh = unitDp * hoverFolderTarget.rowSpan + gapDp * (hoverFolderTarget.rowSpan - 1)
                Box(
                    Modifier
                        .offset {
                            IntOffset(
                                (hoverFolderTarget.col * pitchPx).roundToInt(),
                                (hoverFolderTarget.row * pitchPx).roundToInt(),
                            )
                        }
                        .size(fw, fh)
                        .border(3.dp, scheme.accent)
                        .background(scheme.accent.copy(alpha = 0.24f))
                        .zIndex(24f),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = if (hoverFolderTarget.tile.kind is TileKind.LiveFolder) "Add to folder" else "Create folder",
                        style = PhoneType.Caption.copy(color = Color.White),
                        modifier = Modifier
                            .background(scheme.accent)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            for (placed in packed.tiles) {
                key(placed.tile.id) {
                    val tile = placed.tile
                    val isSelected = editMode && selectedEditTileId == tile.id
                    val isDragging = draggingTileId == tile.id

                    val targetX = (placed.col * pitchPx).roundToInt()
                    val targetY = (placed.row * pitchPx).roundToInt()
                    val animatedOffset by animateIntOffsetAsState(
                        targetValue = IntOffset(targetX, targetY),
                        animationSpec = tween(PhoneMotion.FolderExpandMs, easing = MetroEasings.MetroDecelerate),
                        label = "tilePos",
                    )

                    val tileW = unitDp * placed.colSpan + gapDp * (placed.colSpan - 1)
                    val tileH = unitDp * placed.rowSpan + gapDp * (placed.rowSpan - 1)

                    val flickThresholdPx = with(density) { 38.dp.toPx() }
                    val flickMaxVertPx = with(density) { 26.dp.toPx() }
                    val flickPromoteHorizPx = with(density) { 110.dp.toPx() }
                    val shutterSwipeUpPx = with(density) { 24.dp.toPx() }
                    val latestSwipeCycle by rememberUpdatedState(onSwipeCycleBackdrop)
                    val latestToggleShutter by rememberUpdatedState(onToggleShutter)
                    val latestOverlayOpen by rememberUpdatedState(overlayOpen)
                    val latestTile by rememberUpdatedState(tile)
                    val latestPlaced by rememberUpdatedState(placed)
                    val shutterCapable = tile.kind is TileKind.App ||
                        tile.kind == TileKind.Weather ||
                        tile.kind == TileKind.Music ||
                        tile.kind == TileKind.Calendar ||
                        tile.kind == TileKind.PeopleHub ||
                        tile.kind == TileKind.LiveActivity

                    // Single unified pointerInput keyed ONLY on (tile.id, scopeFoldGroup) so entering Edit Mode
                    // or selecting a tile mid-gesture NEVER cancels the active pointer coroutine!
                    // - Normal mode: immediate vertical swipes yield on the first pixel to 120 Hz verticalScroll;
                    //   brief 160ms–360ms rest + upward slide opens the Tile Shutter; full long-press enters Edit Mode & lifts.
                    // - Edit mode: fast 150ms hold grabs ANY tile immediately; immediate vertical swipes yield cleanly to ScrollState;
                    //   quick horizontal flick on the selected tile cycles its backdrop style live!
                    val dragModifier = Modifier.pointerInput(tile.id, scopeFoldGroup) {
                        val slop = viewConfiguration.touchSlop
                        val longPressMs = viewConfiguration.longPressTimeoutMillis
                        val editGrabMs = 150L
                        val shutterArmMs = 260L
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val t0 = latestTile
                            if (latestOverlayOpen || t0.kind is TileKind.Widget || t0.biometricLocked) return@awaitEachGesture

                            val inEditAtDown = latestEditMode
                            val isSelectedAtDown = inEditAtDown && latestSelectedId == t0.id
                            val canFlickAtDown = isSelectedAtDown && t0.kind !is TileKind.SectionHeader
                            val canShutterAtDown = !inEditAtDown && (
                                t0.kind is TileKind.App ||
                                    t0.kind == TileKind.Weather ||
                                    t0.kind == TileKind.Music ||
                                    t0.kind == TileKind.Calendar ||
                                    t0.kind == TileKind.PeopleHub ||
                                    t0.kind == TileKind.LiveActivity
                                )
                            val downPos = down.position
                            val startMs = SystemClock.uptimeMillis()

                            fun beginLift(initialOffset: Offset, moved: Boolean) {
                                val pSnap = latestPacked
                                val me = pSnap.tiles.firstOrNull { it.tile.id == t0.id } ?: latestPlaced
                                // Collapse any open shutter or Live Folder and compensate row shift so tiles below never jump!
                                val openShutter = pSnap.inlineShutter
                                val openFolder = pSnap.inlineFolder
                                val unshiftedRow = when {
                                    openShutter != null && me.row >= openShutter.startRow ->
                                        (me.row - openShutter.totalRows).coerceAtLeast(0)
                                    openFolder != null && me.row >= openFolder.startRow ->
                                        (me.row - openFolder.totalRows).coerceAtLeast(0)
                                    else -> me.row
                                }
                                if (openShutter != null) {
                                    latestToggleShutter(null)
                                }
                                dragOriginPx = Offset(me.col * latestPitchPx, unshiftedRow * latestPitchPx)
                                dragSpan = me.colSpan to me.rowSpan
                                draggingTileId = t0.id
                                dragOffsetPx = initialOffset
                                dragMovedBeyondTap = moved
                                if (!latestEditMode) {
                                    graph.sounds.play(UiSound.FLYOUT_OPEN)
                                    onEnterEditMode(t0.id)
                                } else if (latestSelectedId != t0.id) {
                                    onSelectEditTile(t0.id)
                                }
                                if (latestHaptic) graph.haptics.gridSnap()
                            }

                            var mode = 0 // 0 = undecided, 1 = dragging, 2 = horizontal flick candidate, 3 = shutter swipe-up
                            var accum = Offset.Zero
                            val holdThresholdMs = if (inEditAtDown) editGrabMs else longPressMs
                            var pointerUp = false

                            // Phase 1: Wait until hold timeout, horizontal flick threshold, shutter hold-up, or vertical scroll yield
                            while (mode == 0) {
                                val elapsed = SystemClock.uptimeMillis() - startMs
                                val remaining = (holdThresholdMs - elapsed).coerceAtLeast(1L)
                                val ev = withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                if (ev == null) {
                                    // Hold threshold reached without moving past slop -> lift tile for dragging!
                                    if (latestOverlayOpen || latestTile.biometricLocked) return@awaitEachGesture
                                    mode = 1
                                    beginLift(Offset.Zero, moved = inEditAtDown)
                                    break
                                }
                                val change = ev.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    pointerUp = true
                                    break
                                }
                                if (change.isConsumed) return@awaitEachGesture
                                accum = change.position - downPos
                                val dist = hypot(accum.x, accum.y)
                                if (dist > slop) {
                                    val elapsedNow = SystemClock.uptimeMillis() - startMs
                                    if (canFlickAtDown && abs(accum.x) > abs(accum.y) * 1.5f) {
                                        // Horizontal flick candidate on the selected tile in Edit Mode
                                        mode = 2
                                        change.consume()
                                        break
                                    } else if (canShutterAtDown && elapsedNow >= shutterArmMs && accum.y < -slop && abs(accum.y) > abs(accum.x) * 1.4f) {
                                        // Brief rest + slide up opens the Inline Tile Shutter without hijacking normal fling scrolling!
                                        mode = 3
                                        change.consume()
                                        break
                                    } else {
                                        // Yield immediately without consuming so verticalScroll / HorizontalPager stay 100% smooth!
                                        return@awaitEachGesture
                                    }
                                }
                            }
                            if (pointerUp) return@awaitEachGesture

                            // Phase 2: Track active drag, horizontal flick, or shutter swipe-up until release
                            while (true) {
                                val ev = awaitPointerEvent()
                                val change = ev.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    if (mode == 2) {
                                        val elapsed = SystemClock.uptimeMillis() - startMs
                                        if (elapsed < 280L &&
                                            abs(accum.x) >= flickThresholdPx &&
                                            abs(accum.x) > abs(accum.y) * 1.6f
                                        ) {
                                            latestSwipeCycle(t0.id, if (accum.x > 0f) 1 else -1)
                                        }
                                    } else if (mode == 3) {
                                        if (accum.y <= -shutterSwipeUpPx) {
                                            val isLockedApp = (t0.kind as? TileKind.App)?.let {
                                                it.appKey in graph.lockedAppKeys.value ||
                                                    it.appKey.value.substringBefore('/') in graph.lockedPackages.value
                                            } ?: false
                                            if (isLockedApp) {
                                                graph.biometrics.authenticate(context, "Unlock tile shutter", onSuccess = {
                                                    graph.sounds.play(UiSound.FLYOUT_OPEN)
                                                    if (latestHaptic) graph.haptics.gridSnap()
                                                    latestToggleShutter(t0.id)
                                                })
                                            } else {
                                                graph.sounds.play(UiSound.FLYOUT_OPEN)
                                                if (latestHaptic) graph.haptics.gridSnap()
                                                latestToggleShutter(t0.id)
                                            }
                                        }
                                    } else if (mode == 1) {
                                        val p = latestPlaced
                                        commitTileDrop(latestTile, p.col, p.row, p.colSpan, p.rowSpan)
                                    }
                                    break
                                }
                                val delta = change.positionChange()
                                change.consume()
                                accum += delta
                                if (mode == 2) {
                                    val elapsed = SystemClock.uptimeMillis() - startMs
                                    val stillFlick = elapsed < 240L &&
                                        abs(accum.y) < flickMaxVertPx &&
                                        abs(accum.x) < flickPromoteHorizPx
                                    if (!stillFlick) {
                                        mode = 1
                                        beginLift(accum, moved = true)
                                    }
                                } else if (mode == 1) {
                                    dragOffsetPx += delta
                                    if (!dragMovedBeyondTap && hypot(dragOffsetPx.x, dragOffsetPx.y) > 12f) {
                                        dragMovedBeyondTap = true
                                    }
                                }
                            }
                        }
                    }

                    fun runTileAction() {
                        when (val k = tile.kind) {
                            is TileKind.App -> {
                                graph.recordAppLaunch(k.appKey, isPrivateSpace = appsByKey[k.appKey]?.isPrivateSpace == true)
                                graph.sounds.play(UiSound.LAUNCH)
                                if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                    graph.catalog.launch(k.appKey)
                                }
                            }
                            is TileKind.AppPair -> {
                                graph.sounds.play(UiSound.LAUNCH)
                                if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                    if (posture == ScreenPosture.UNFOLDED_INNER) {
                                        graph.catalog.launch(k.primaryKey)
                                        graph.catalog.launchAdjacent(k.secondaryKey)
                                    } else {
                                        graph.catalog.launch(k.primaryKey)
                                    }
                                }
                            }
                            is TileKind.LiveFolder -> {
                                val collapsing = expandedFolderId == tile.id
                                graph.sounds.play(if (collapsing) UiSound.FLYOUT_CLOSE else UiSound.FLYOUT_OPEN)
                                if (collapsing) {
                                    graph.biometrics.lockFolder(tile.id)
                                    onToggleFolder(null)
                                } else {
                                    onToggleFolder(tile.id)
                                }
                            }
                            TileKind.FocusToggle -> {
                                graph.sounds.play(UiSound.SELECT)
                                val next = when (activeFocus) {
                                    FocusProfile.DEFAULT -> FocusProfile.WORK
                                    FocusProfile.WORK -> FocusProfile.QUIET_NIGHT
                                    FocusProfile.QUIET_NIGHT -> FocusProfile.DEFAULT
                                }
                                scope.launch { graph.settings.update { it.copy(focusProfile = next) } }
                            }
                            TileKind.ScreenTime -> {
                                graph.sounds.play(UiSound.SELECT)
                                if (!graph.screenTime.hasAccess) {
                                    graph.screenTime.openUsageAccessSettings()
                                } else {
                                    scope.launch { graph.screenTime.refresh() }
                                }
                            }
                            TileKind.ContextualNextUp -> {
                                val rec = nextUp ?: return
                                when (val t = rec.target) {
                                    is NextUpTarget.SingleApp -> {
                                        graph.sounds.play(UiSound.LAUNCH)
                                        if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                        turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                            graph.catalog.launch(t.app.key)
                                        }
                                    }
                                    is NextUpTarget.LaunchPair -> {
                                        graph.sounds.play(UiSound.LAUNCH)
                                        if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                        turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                            graph.catalog.launch(t.primary.key)
                                            if (posture == ScreenPosture.UNFOLDED_INNER) {
                                                graph.catalog.launchAdjacent(t.secondary.key)
                                            }
                                        }
                                    }
                                    NextUpTarget.OpenMusicHub -> {
                                        val musicLocked = (graph.layouts.coverTiles.value + graph.layouts.innerTiles.value)
                                            .any { it.kind == TileKind.Music && it.biometricLocked }
                                        val openMusic = {
                                            graph.sounds.play(UiSound.SELECT)
                                            onLaunchSystemKind(TileKind.Music)
                                        }
                                        if (musicLocked) {
                                            graph.biometrics.authenticate(context, "Unlock Music Hub", onSuccess = { openMusic() })
                                        } else {
                                            openMusic()
                                        }
                                    }
                                }
                            }
                            is TileKind.InstallPlaceholder -> {
                                graph.sounds.play(UiSound.SELECT)
                                graph.openPlayStorePackage(k.packageName)
                            }
                            is TileKind.WebBookmark -> {
                                graph.sounds.play(UiSound.LAUNCH)
                                graph.actions.start(
                                    Intent(Intent.ACTION_VIEW, k.url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE),
                                )
                            }
                            is TileKind.DirectContact -> {
                                graph.sounds.play(UiSound.LAUNCH)
                                graph.actions.start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", k.phoneNumber, null)))
                            }
                            is TileKind.AppShortcut -> {
                                graph.sounds.play(UiSound.LAUNCH)
                                if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                    if (!graph.catalog.launchShortcutById(k.packageName, k.shortcutId)) {
                                        Toast.makeText(context, "Shortcut is no longer available.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            is TileKind.SectionHeader -> Unit
                            TileKind.SwitchToHandheld -> {
                                graph.sounds.play(UiSound.LAUNCH)
                                if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                if (onSwitchToHandheld != null) {
                                    onSwitchToHandheld()
                                } else {
                                    Toast.makeText(context, "Handheld Dashboard mode is only available in the unified Metro app.", Toast.LENGTH_SHORT).show()
                                }
                            }
                            TileKind.LiveActivity -> {
                                val privateSerials = appsByKey.values.filter { it.isPrivateSpace }.map { it.userSerial }.toSet()
                                val active = liveProgressByPkg.values
                                    .filter {
                                        it.packageName !in lockedPkgs &&
                                            it.userSerial !in privateSerials &&
                                            !BriefingEngine.isSensitivePackage(it.packageName)
                                    }
                                    .maxByOrNull { it.postTime }
                                if (active != null && CoreNotificationMapper.openNotification(context, graph.notifHub, active.key)) {
                                    graph.sounds.play(UiSound.LAUNCH)
                                } else {
                                    graph.sounds.play(UiSound.SELECT)
                                    onToggleShutter(tile.id)
                                }
                            }
                            is TileKind.QuickAction -> {
                                graph.sounds.play(UiSound.SELECT)
                                handleQuickAction(k.action, graph)
                            }
                            // Built-in Metro Mini-Hubs respect Hub-First preference (or launch directly when toggled off!)
                            TileKind.PeopleHub, TileKind.Weather, TileKind.Calendar, TileKind.Music -> {
                                val hubCode = when (k) {
                                    TileKind.PeopleHub -> "people"
                                    TileKind.Weather -> "weather"
                                    TileKind.Calendar -> "calendar"
                                    TileKind.Music -> "music"
                                    else -> ""
                                }
                                if (prefs.shouldOpenHubFirst(hubCode)) {
                                    graph.sounds.play(UiSound.SELECT)
                                    onLaunchSystemKind(k)
                                } else {
                                    graph.sounds.play(UiSound.LAUNCH)
                                    if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                    turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                        onOpenFullHubApp(k)
                                    }
                                }
                            }
                            TileKind.DailyBriefing -> {
                                graph.sounds.play(UiSound.SELECT)
                                onLaunchSystemKind(k)
                            }
                            else -> {
                                graph.sounds.play(UiSound.LAUNCH)
                                if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                                turnstile.triggerLaunch(tile.id, visibleTopRow()) {
                                    onLaunchSystemKind(k)
                                }
                            }
                        }
                    }

                    MetroStartTileView(
                        tile = tile,
                        colSpan = placed.colSpan,
                        rowSpan = placed.rowSpan,
                        widthDp = tileW,
                        heightDp = tileH,
                        prefs = prefs,
                        appsByKey = appsByKey,
                        notifsByPkg = notifsByPkg,
                        totalNotifCount = totalNotifCount,
                        liveProgressByPkg = liveProgressByPkg,
                        clockSnap = clockSnap,
                        torchOn = torchOn,
                        audioRoute = audioRoute,
                        nowPlaying = nowPlaying,
                        calendarItems = calendarItems,
                        weatherSnap = weatherSnap,
                        contacts = contacts,
                        photos = photos,
                        screenTime = screenTime,
                        activeFocus = activeFocus,
                        briefingDigest = briefingDigest,
                        nextUp = nextUp,
                        lockedKeys = lockedKeys,
                        lockedPkgs = lockedPkgs,
                        overlayOpen = overlayOpen,
                        editMode = editMode,
                        isSelectedForEdit = isSelected,
                        isDragging = isDragging && dragMovedBeyondTap,
                        dragHandlesLongPress = !overlayOpen && tile.kind !is TileKind.Widget && !tile.biometricLocked,
                        controllerConnected = controllerConnected,
                        isShutterExpanded = expandedShutterId == tile.id,
                        onOpenShutter = if (shutterCapable) {
                            {
                                val isLockedApp = (tile.kind as? TileKind.App)?.let {
                                    it.appKey in graph.lockedAppKeys.value ||
                                        it.appKey.value.substringBefore('/') in graph.lockedPackages.value
                                } ?: false
                                if (tile.biometricLocked || isLockedApp) {
                                    graph.biometrics.authenticate(context, "Unlock tile shutter", onSuccess = {
                                        onToggleShutter(tile.id)
                                    })
                                } else {
                                    onToggleShutter(tile.id)
                                }
                            }
                        } else {
                            null
                        },
                        onTap = {
                            if (editMode) {
                                if (tile.biometricLocked && !isSelected) {
                                    graph.biometrics.authenticate(context, "Edit locked tile", onSuccess = {
                                        graph.sounds.play(UiSound.FOCUS)
                                        onSelectEditTile(tile.id)
                                    })
                                } else {
                                    graph.sounds.play(UiSound.FOCUS)
                                    onSelectEditTile(tile.id)
                                }
                                return@MetroStartTileView
                            }
                            val lockedByKey = when (val k = tile.kind) {
                                is TileKind.App -> k.appKey in graph.lockedAppKeys.value ||
                                    k.appKey.value.substringBefore('/').substringBefore("#u") in graph.lockedPackages.value
                                is TileKind.AppPair -> k.primaryKey in graph.lockedAppKeys.value ||
                                    k.secondaryKey in graph.lockedAppKeys.value ||
                                    k.primaryKey.value.substringBefore('/').substringBefore("#u") in graph.lockedPackages.value ||
                                    k.secondaryKey.value.substringBefore('/').substringBefore("#u") in graph.lockedPackages.value
                                is TileKind.AppShortcut -> k.packageName in graph.lockedPackages.value
                                is TileKind.LiveFolder -> k.children.any {
                                    it.appKey in graph.lockedAppKeys.value ||
                                        it.appKey.value.substringBefore('/').substringBefore("#u") in graph.lockedPackages.value
                                }
                                else -> false
                            }
                            val needsBio = (tile.biometricLocked || lockedByKey) && !(
                                tile.kind is TileKind.LiveFolder &&
                                    (expandedFolderId == tile.id || graph.biometrics.isFolderUnlocked(tile.id))
                                )
                            if (needsBio) {
                                graph.biometrics.authenticate(
                                    activityContext = context,
                                    title = "Unlock private tile",
                                    onSuccess = {
                                        if (tile.kind is TileKind.LiveFolder) {
                                            graph.biometrics.markFolderUnlocked(tile.id)
                                        }
                                        runTileAction()
                                    },
                                )
                            } else {
                                runTileAction()
                            }
                        },
                        onLongPress = {
                            val enterEdit = {
                                graph.sounds.play(UiSound.FLYOUT_OPEN)
                                onEnterEditMode(tile.id)
                            }
                            if (tile.biometricLocked && !isSelected) {
                                graph.biometrics.authenticate(context, "Edit locked tile", onSuccess = { enterEdit() })
                            } else {
                                enterEdit()
                            }
                        },
                        onUnpin = {
                            val doUnpin = {
                                graph.sounds.play(UiSound.BACK)
                                if (expandedFolderId == tile.id) {
                                    graph.biometrics.lockFolder(tile.id)
                                    onToggleFolder(null)
                                }
                                scope.launch {
                                    graph.layouts.unpin(posture, tile.id) { wid -> graph.widgets.deleteId(wid) }
                                }
                            }
                            if (tile.biometricLocked) {
                                graph.biometrics.authenticate(context, "Unpin locked tile", onSuccess = { doUnpin() })
                            } else {
                                doUnpin()
                            }
                        },
                        onResize = {
                            val doResize = {
                                graph.sounds.play(UiSound.SELECT)
                                scope.launch {
                                    graph.layouts.cycleSpan(posture, tile.id, prefs.allowLargeTiles)
                                }
                                Unit
                            }
                            if (tile.biometricLocked) {
                                graph.biometrics.authenticate(context, "Resize locked tile", onSuccess = { doResize() })
                            } else {
                                doResize()
                            }
                        },
                        modifier = Modifier
                            .offset {
                                if (isDragging) {
                                    IntOffset(
                                        (dragOriginPx.x + dragOffsetPx.x).roundToInt(),
                                        (dragOriginPx.y + dragOffsetPx.y).roundToInt(),
                                    )
                                } else {
                                    animatedOffset
                                }
                            }
                            // Dragged tiles float above everything; selected tiles stay above the top bleed bar!
                            .zIndex(if (isDragging) 30f else if (isSelected) 22f else 0f)
                            .then(dragModifier)
                            .turnstileFeatherItem(
                                itemId = tile.id,
                                gridRow = placed.row,
                                gridCol = placed.col,
                                style = prefs.launchTransition,
                            ),
                    )
                }
            }

            val drawer = packed.inlineFolder
            if (drawer != null) {
                val drawerTopPx = (drawer.startRow * pitchPx).roundToInt()
                val drawerHeightDp = unitDp * drawer.totalRows + gapDp * (drawer.totalRows - 1)
                InlineLiveFolderView(
                    drawer = drawer,
                    unitDp = unitDp,
                    gapDp = gapDp,
                    pitchPx = pitchPx,
                    prefs = prefs,
                    appsByKey = appsByKey,
                    onRename = { newName ->
                        scope.launch { graph.layouts.renameFolder(posture, drawer.folderTile.id, newName) }
                    },
                    onClose = {
                        graph.biometrics.lockFolder(drawer.folderTile.id)
                        onToggleFolder(null)
                    },
                    onLaunchChild = { child ->
                        val doLaunch = {
                            graph.sounds.play(UiSound.LAUNCH)
                            if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                            if (drawer.folderTile.biometricLocked) {
                                graph.biometrics.lockFolder(drawer.folderTile.id)
                                onToggleFolder(null)
                            }
                            turnstile.triggerLaunch(child.id, visibleTopRow()) {
                                graph.catalog.launch(child.appKey)
                            }
                        }
                        if (child.appKey in lockedKeys && !drawer.folderTile.biometricLocked) {
                            graph.biometrics.authenticate(context, "Unlock private app", onSuccess = { doLaunch() })
                        } else {
                            doLaunch()
                        }
                    },
                    onResizeChild = { child ->
                        graph.sounds.play(UiSound.SELECT)
                        scope.launch {
                            graph.layouts.cycleFolderChildSpan(posture, drawer.folderTile.id, child.id)
                        }
                    },
                    onExtractChild = { child ->
                        graph.sounds.play(UiSound.BACK)
                        if (drawer.folderKind.children.size <= 1) {
                            graph.biometrics.lockFolder(drawer.folderTile.id)
                            onToggleFolder(null)
                        }
                        scope.launch {
                            graph.layouts.unpinOrExtractFolderChild(
                                posture = posture,
                                folderTileId = drawer.folderTile.id,
                                childId = child.id,
                                moveToStart = true,
                            )
                        }
                    },
                    onRemoveChild = { child ->
                        graph.sounds.play(UiSound.BACK)
                        if (drawer.folderKind.children.size <= 1) {
                            graph.biometrics.lockFolder(drawer.folderTile.id)
                            onToggleFolder(null)
                        }
                        scope.launch {
                            graph.layouts.unpinOrExtractFolderChild(
                                posture = posture,
                                folderTileId = drawer.folderTile.id,
                                childId = child.id,
                                moveToStart = false,
                            )
                        }
                    },
                    onMoveChild = { child, delta ->
                        graph.sounds.play(UiSound.FOCUS)
                        scope.launch {
                            graph.layouts.moveFolderChild(posture, drawer.folderTile.id, child.id, delta)
                        }
                    },
                    onAddApps = {
                        graph.sounds.play(UiSound.SELECT)
                        onAddAppsToFolder(drawer.folderTile.id)
                    },
                    onDissolveFolder = {
                        graph.sounds.play(UiSound.BACK)
                        graph.biometrics.lockFolder(drawer.folderTile.id)
                        onToggleFolder(null)
                        scope.launch { graph.layouts.dissolveFolder(posture, drawer.folderTile.id) }
                    },
                    modifier = Modifier
                        .offset { IntOffset(0, drawerTopPx) }
                        .fillMaxWidth()
                        .height(drawerHeightDp)
                        .zIndex(8f),
                )
            }

            val shutter = packed.inlineShutter
            if (shutter != null) {
                val shutterTopPx = (shutter.startRow * pitchPx).roundToInt()
                val shutterHeightDp = unitDp * shutter.totalRows + gapDp * (shutter.totalRows - 1)
                InlineTileShutterView(
                    shutter = shutter,
                    gapDp = gapDp,
                    pitchPx = pitchPx,
                    posture = posture,
                    prefs = prefs,
                    appsByKey = appsByKey,
                    notifsByPkg = notifsByPkg,
                    liveProgressByPkg = liveProgressByPkg,
                    lockedPkgs = lockedPkgs,
                    weatherSnap = weatherSnap,
                    nowPlaying = nowPlaying,
                    calendarItems = calendarItems,
                    contacts = contacts,
                    onClose = { onToggleShutter(null) },
                    onCustomize = { onCustomizeTile(shutter.tile.id) },
                    onLaunchTile = {
                        onToggleShutter(null)
                        when (val k = shutter.tile.kind) {
                            is TileKind.App -> {
                                graph.recordAppLaunch(k.appKey, isPrivateSpace = appsByKey[k.appKey]?.isPrivateSpace == true)
                                graph.sounds.play(UiSound.LAUNCH)
                                turnstile.triggerLaunch(shutter.tile.id, visibleTopRow()) {
                                    graph.catalog.launch(k.appKey)
                                }
                            }
                            TileKind.Weather, TileKind.Music, TileKind.Calendar, TileKind.PeopleHub -> {
                                graph.sounds.play(UiSound.SELECT)
                                onLaunchSystemKind(k)
                            }
                            TileKind.LiveActivity -> {
                                val privateSerials = appsByKey.values.filter { it.isPrivateSpace }.map { it.userSerial }.toSet()
                                val active = liveProgressByPkg.values
                                    .filter {
                                        it.packageName !in lockedPkgs &&
                                            it.userSerial !in privateSerials &&
                                            !BriefingEngine.isSensitivePackage(it.packageName)
                                    }
                                    .maxByOrNull { it.postTime }
                                if (active != null) CoreNotificationMapper.openNotification(context, graph.notifHub, active.key)
                            }
                            else -> Unit
                        }
                    },
                    modifier = Modifier
                        .offset { IntOffset(0, shutterTopPx) }
                        .fillMaxWidth()
                        .height(shutterHeightDp)
                        .zIndex(9f),
                )
            }
        }
    }
}

@Composable
private fun InlineTileShutterView(
    shutter: GridPacker.InlineShutterDrawer,
    gapDp: Dp,
    pitchPx: Float,
    posture: ScreenPosture,
    prefs: PhonePrefs,
    appsByKey: Map<AppKey, AppEntry>,
    notifsByPkg: Map<String, List<MetroNotification>>,
    liveProgressByPkg: Map<String, LiveProgressNotification>,
    lockedPkgs: Set<String>,
    weatherSnap: WeatherSnapshot?,
    nowPlaying: NowPlaying?,
    calendarItems: List<CalendarAgendaItem>,
    contacts: List<ContactTileAvatar>,
    onClose: () -> Unit,
    onCustomize: () -> Unit,
    onLaunchTile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val tile = shutter.tile
    val kind = tile.kind

    val appEntry = (kind as? TileKind.App)?.let { appsByKey[it.appKey] }
    val title = tile.customLabel ?: when (kind) {
        is TileKind.App -> appEntry?.label ?: kind.appKey.value.substringAfterLast('.')
        TileKind.Weather -> "Weather"
        TileKind.Music -> "Music"
        TileKind.Calendar -> "Calendar"
        TileKind.PeopleHub -> "People"
        TileKind.LiveActivity -> "Live activity"
        else -> "Tile"
    }

    var shortcuts by remember(tile.id) { mutableStateOf<List<AppShortcutItem>>(emptyList()) }
    LaunchedEffect(tile.id, appEntry?.packageName) {
        val pkg = appEntry?.packageName
        shortcuts = if (pkg != null && !appEntry.isWorkProfile && !appEntry.isPrivateSpace) {
            withContext(Dispatchers.IO) { graph.catalog.queryShortcuts(pkg, limit = 4) }
        } else {
            emptyList()
        }
    }

    var replyTargetKey by remember(tile.id) { mutableStateOf<Pair<String, Int>?>(null) }
    var replyDraft by remember(tile.id) { mutableStateOf("") }
    var copiedOtpKey by remember(tile.id) { mutableStateOf<String?>(null) }
    val replyFocusRequester = remember(tile.id) { FocusRequester() }
    LaunchedEffect(replyTargetKey) {
        if (replyTargetKey != null) {
            runCatching { replyFocusRequester.requestFocus() }
        }
    }

    Box(modifier = modifier) {
        val gapPx = with(density) { gapDp.toPx() }
        val caretX = (shutter.pointerCenterUnits * pitchPx - gapPx * 0.5f).roundToInt()
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .align(Alignment.TopStart)
                .zIndex(2f),
        ) {
            val cx = caretX.toFloat().coerceIn(18f, size.width - 18f)
            val tri = Path().apply {
                moveTo(cx - 12f, size.height)
                lineTo(cx, 0f)
                lineTo(cx + 12f, size.height)
                close()
            }
            drawPath(tri, scheme.surface)
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 8.dp)
                .background(scheme.surface)
                .border(1.dp, scheme.accent.copy(alpha = 0.7f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Header row
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = title.eraCase(prefs.headerEra),
                    style = PhoneType.BodyBold.copy(color = scheme.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        text = "open",
                        style = PhoneType.Caption.copy(color = scheme.accent),
                        modifier = Modifier.clickable(onClick = onLaunchTile).padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    BasicText(
                        text = "customize",
                        style = PhoneType.Caption.copy(color = scheme.textSecondary),
                        modifier = Modifier.clickable(onClick = onCustomize).padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    Box(
                        Modifier
                            .size(32.dp)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        MetroGlyphIcon(
                            MetroGlyph.CLOSE,
                            tint = scheme.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (kind) {
                    is TileKind.App -> {
                        val profilePkgKey = appEntry?.let { "${it.packageName}#${it.userSerial}" }
                        val appNotifs = if (profilePkgKey != null && !prefs.hideNotificationBody && !tile.biometricLocked) {
                            notifsByPkg[profilePkgKey].orEmpty()
                        } else {
                            emptyList()
                        }
                        if (appNotifs.isNotEmpty()) {
                            for (n in appNotifs.take(2)) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(scheme.surfaceSubtle)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        BasicText(
                                            text = n.title.ifEmpty { n.appLabel },
                                            style = PhoneType.Caption.copy(color = scheme.textPrimary),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f).clickable {
                                                CoreNotificationMapper.openNotification(context, graph.notifHub, n.key)
                                                onClose()
                                            },
                                        )
                                        if (n.clearable) {
                                            BasicText(
                                                text = "dismiss",
                                                style = PhoneType.Caption.copy(color = scheme.textMuted),
                                                modifier = Modifier
                                                    .clickable {
                                                        graph.sounds.play(UiSound.BACK)
                                                        graph.notifHub.cancel(n.key)
                                                    }
                                                    .padding(start = 8.dp),
                                            )
                                        }
                                    }
                                    if (n.text.isNotEmpty()) {
                                        BasicText(
                                            text = n.text,
                                            style = PhoneType.Caption.copy(color = scheme.textSecondary),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        n.otpCode?.let { otp ->
                                            MetroOutlineChip(
                                                text = if (copiedOtpKey == n.key) "copied" else "copy $otp",
                                                selected = copiedOtpKey == n.key,
                                                onClick = {
                                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                                    val clip = ClipData.newPlainText("Code", otp).apply {
                                                        description.extras = PersistableBundle().apply {
                                                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                                        }
                                                    }
                                                    cm?.setPrimaryClip(clip)
                                                    graph.sounds.play(UiSound.SELECT)
                                                    copiedOtpKey = n.key
                                                },
                                            )
                                        }
                                        for (act in n.actions.take(2)) {
                                            MetroOutlineChip(
                                                text = act.title.lowercase(),
                                                selected = replyTargetKey == (n.key to act.index),
                                                onClick = {
                                                    graph.sounds.play(UiSound.SELECT)
                                                    if (act.hasRemoteInput) {
                                                        replyTargetKey = if (replyTargetKey == (n.key to act.index)) null else (n.key to act.index)
                                                        replyDraft = ""
                                                    } else {
                                                        CoreNotificationMapper.triggerAction(context, graph.notifHub, n.key, act.index)
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    val activeReply = replyTargetKey
                                    if (activeReply != null && activeReply.first == n.key) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                Modifier
                                                    .weight(1f)
                                                    .border(1.dp, scheme.accent)
                                                    .background(scheme.canvas)
                                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                            ) {
                                                if (replyDraft.isEmpty()) {
                                                    BasicText("type quick reply...", style = PhoneType.Caption.copy(color = scheme.textMuted))
                                                }
                                                BasicTextField(
                                                    value = replyDraft,
                                                    onValueChange = { replyDraft = it },
                                                    singleLine = true,
                                                    textStyle = PhoneType.Caption.copy(color = scheme.textPrimary),
                                                    cursorBrush = SolidColor(scheme.accent),
                                                    modifier = Modifier.fillMaxWidth().focusRequester(replyFocusRequester),
                                                )
                                            }
                                            MetroOutlineChip("send", selected = true, onClick = {
                                                if (replyDraft.isNotBlank()) {
                                                    val sent = CoreNotificationMapper.sendDirectReply(
                                                        context,
                                                        graph.notifHub,
                                                        activeReply.first,
                                                        activeReply.second,
                                                        replyDraft,
                                                    )
                                                    if (sent) {
                                                        graph.sounds.play(UiSound.SELECT)
                                                        replyDraft = ""
                                                        replyTargetKey = null
                                                    } else {
                                                        Toast.makeText(context, "Reply could not be sent.", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            })
                                        }
                                    }
                                }
                            }
                        }

                        if (shortcuts.isNotEmpty()) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for (sc in shortcuts) {
                                    Row(
                                        Modifier
                                            .border(1.dp, scheme.searchBorder)
                                            .background(scheme.surfaceSubtle),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        BasicText(
                                            text = sc.label,
                                            style = PhoneType.Caption.copy(color = scheme.textPrimary),
                                            maxLines = 1,
                                            modifier = Modifier
                                                .clickable {
                                                    graph.sounds.play(UiSound.LAUNCH)
                                                    onClose()
                                                    graph.catalog.launchShortcutById(sc.packageName, sc.shortcutId)
                                                }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                        )
                                        BasicText(
                                            text = "+ pin",
                                            style = PhoneType.Caption.copy(color = scheme.accent),
                                            modifier = Modifier
                                                .clickable {
                                                    graph.sounds.play(UiSound.SELECT)
                                                    scope.launch {
                                                        graph.layouts.pinTile(
                                                            posture,
                                                            TileKind.AppShortcut(sc.packageName, sc.shortcutId, sc.label),
                                                            TileSpan.MEDIUM,
                                                        )
                                                    }
                                                    Toast.makeText(context, "Pinned '${sc.label}' to Start", Toast.LENGTH_SHORT).show()
                                                }
                                                .padding(end = 8.dp, top = 6.dp, bottom = 6.dp),
                                        )
                                    }
                                }
                            }
                        } else if (appNotifs.isEmpty()) {
                            BasicText(
                                text = "No unread alerts or shortcuts for $title right now.",
                                style = PhoneType.Caption.copy(color = scheme.textSecondary),
                            )
                        }
                    }

                    TileKind.Weather -> {
                        if (weatherSnap != null) {
                            BasicText(
                                text = "${weatherSnap.city}: ${weatherSnap.tempDegrees}° · ${weatherSnap.condition.label} (H ${weatherSnap.highDegrees}° / L ${weatherSnap.lowDegrees}°)",
                                style = PhoneType.Body.copy(color = scheme.textPrimary),
                            )
                            BasicText(
                                text = "Tomorrow: ${weatherSnap.tomorrowHigh}° · ${weatherSnap.tomorrowCondition.label}",
                                style = PhoneType.Caption.copy(color = scheme.textSecondary),
                            )
                        } else {
                            BasicText("Weather data loading...", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetroOutlineChip("refresh", false, {
                                graph.sounds.play(UiSound.SELECT)
                                scope.launch { graph.weather.loadCachedOrFetch(prefs.weatherCity, prefs.weatherLat, prefs.weatherLon, prefs.useCelsius, force = true) }
                            })
                            MetroOutlineChip("open weather hub", true, onLaunchTile)
                        }
                    }

                    TileKind.Music -> {
                        if (nowPlaying != null) {
                            BasicText("${nowPlaying.title} — ${nowPlaying.artist}", style = PhoneType.Body.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetroOutlineChip("prev", false, { graph.nowPlaying.previous() })
                                MetroOutlineChip(if (nowPlaying.playing) "pause" else "play", true, { graph.nowPlaying.playPause() })
                                MetroOutlineChip("next", false, { graph.nowPlaying.next() })
                            }
                        } else {
                            BasicText("Nothing playing right now.", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                        }
                    }

                    TileKind.Calendar -> {
                        if (calendarItems.isEmpty()) {
                            BasicText("No upcoming events.", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                        } else {
                            for (ev in calendarItems.take(2)) {
                                BasicText("${ev.timeLabel} · ${ev.title}", style = PhoneType.Caption.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    TileKind.PeopleHub -> {
                        if (contacts.isEmpty()) {
                            BasicText("No favorite contacts synced yet.", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                        } else {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (c in contacts.take(4)) {
                                    MetroOutlineChip(
                                        text = if (c.phoneNumber.isNotBlank()) "☎ ${c.displayName.take(12)}" else c.displayName.take(12),
                                        selected = false,
                                        onClick = {
                                            graph.sounds.play(UiSound.LAUNCH)
                                            onClose()
                                            if (c.phoneNumber.isNotBlank()) {
                                                graph.actions.start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.phoneNumber, null)))
                                            } else {
                                                val uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, c.id)
                                                graph.actions.start(Intent(Intent.ACTION_VIEW, uri))
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    TileKind.LiveActivity -> {
                        val privateSerials = remember(appsByKey) {
                            appsByKey.values.filter { it.isPrivateSpace }.map { it.userSerial }.toSet()
                        }
                        val safeList = liveProgressByPkg.values
                            .filter {
                                it.packageName !in lockedPkgs &&
                                    it.userSerial !in privateSerials &&
                                    !BriefingEngine.isSensitivePackage(it.packageName)
                            }
                            .sortedByDescending { it.postTime }
                        if (safeList.isEmpty()) {
                            BasicText("No active live activities (rideshares, deliveries, timers, downloads).", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                        } else {
                            for (act in safeList.take(3)) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(scheme.surfaceSubtle)
                                        .clickable {
                                            CoreNotificationMapper.openNotification(context, graph.notifHub, act.key)
                                            onClose()
                                        }
                                        .padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    BasicText(
                                        text = "${act.title}${if (act.statusText.isNotEmpty()) " · ${act.statusText}" else ""}",
                                        style = PhoneType.Caption.copy(color = scheme.textPrimary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    act.progress?.let { p ->
                                        BasicText("${(p * 100f).roundToInt()}%", style = PhoneType.Caption.copy(color = scheme.accent))
                                    }
                                }
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun MetroPanoramaHubPane(
    prefs: PhonePrefs,
    clockSnap: ClockBatterySnapshot,
    weatherSnap: WeatherSnapshot?,
    calendarItems: List<CalendarAgendaItem>,
    notifications: List<MetroNotification>,
    nowPlaying: NowPlaying?,
    topClearance: Dp,
    bottomClearance: Dp,
    onOpenAllApps: () -> Unit,
    onLaunchSystemKind: (TileKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val coverAll by graph.layouts.coverTiles.collectAsState()
    val innerAll by graph.layouts.innerTiles.collectAsState()
    val calendarLocked = remember(coverAll, innerAll) {
        (coverAll + innerAll).any { it.kind == TileKind.Calendar && it.biometricLocked }
    }
    val musicLocked = remember(coverAll, innerAll) {
        (coverAll + innerAll).any { it.kind == TileKind.Music && it.biometricLocked }
    }
    var activePivot by remember { mutableIntStateOf(0) }
    val pivots = listOf("Glance", "Music", "Inbox")

    Column(
        modifier = modifier.padding(top = topClearance + 4.dp, bottom = bottomClearance, end = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                pivots.forEachIndexed { idx, title ->
                    BasicText(
                        text = title.eraCase(prefs.headerEra),
                        style = PhoneType.PanoramaTitle.copy(
                            color = if (activePivot == idx) scheme.textPrimary else scheme.textMuted,
                        ),
                        modifier = Modifier.clickable {
                            graph.sounds.play(UiSound.PANE)
                            activePivot = idx
                        },
                    )
                }
            }

            val weatherSummary = weatherSnap?.let { "${it.tempDegrees}° ${it.condition.label}" } ?: prefs.weatherCity
            BasicText(
                text = "${clockSnap.dateText} · $weatherSummary".eraCase(prefs.headerEra),
                style = PhoneType.Body.copy(color = scheme.textSecondary),
                modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
            )

            when (activePivot) {
                0 -> {
                    BasicText(
                        text = "UP NEXT",
                        style = PhoneType.SectionLabel.copy(color = scheme.accent),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    if (calendarLocked) {
                        BasicText(
                            text = "Calendar is biometrically locked — tap to unlock.",
                            style = PhoneType.Body.copy(color = scheme.textSecondary),
                            modifier = Modifier
                                .clickable {
                                    graph.biometrics.authenticate(context, "Unlock Calendar", onSuccess = {
                                        onLaunchSystemKind(TileKind.Calendar)
                                    })
                                }
                                .padding(bottom = 16.dp),
                        )
                    } else if (calendarItems.isEmpty()) {
                        BasicText(
                            text = if (graph.calendar.hasPermission) "No upcoming events in the next 72 hours." else "Tap Calendar tile or Settings → Live to enable agenda.",
                            style = PhoneType.Body.copy(color = scheme.textSecondary),
                            modifier = Modifier
                                .clickable { onLaunchSystemKind(TileKind.Calendar) }
                                .padding(bottom = 16.dp),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 18.dp)) {
                            for (ev in calendarItems) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min)
                                        .clickable { onLaunchSystemKind(TileKind.Calendar) },
                                ) {
                                    Box(Modifier.width(3.dp).fillMaxHeight().background(scheme.accent))
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        BasicText(ev.title, style = PhoneType.AppListRow.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = if (ev.location.isNotEmpty()) "${ev.timeLabel} · ${ev.location}" else ev.timeLabel
                                        BasicText(sub, style = PhoneType.Caption.copy(color = scheme.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }

                    BasicText(
                        text = "WHAT'S NEW",
                        style = PhoneType.SectionLabel.copy(color = scheme.accent),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    if (notifications.isEmpty()) {
                        BasicText(
                            text = if (graph.hasNotificationAccess) "All caught up — zero unread notifications." else "Grant Notification Access in Settings → Live to stream messages here.",
                            style = PhoneType.Body.copy(color = scheme.textSecondary),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (n in notifications.take(5)) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            CoreNotificationMapper.openNotification(context, graph.notifHub, n.key)
                                        },
                                ) {
                                    BasicText(
                                        text = "${n.appLabel}${if (n.title.isNotEmpty()) " · ${n.title}" else ""}",
                                        style = PhoneType.BodyBold.copy(color = scheme.textPrimary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!prefs.hideNotificationBody && n.text.isNotEmpty()) {
                                        BasicText(
                                            text = n.text,
                                            style = PhoneType.Caption.copy(color = scheme.textSecondary),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    if (musicLocked) {
                        BasicText(
                            text = "Music hub is locked.",
                            style = PhoneType.Body.copy(color = scheme.textSecondary),
                        )
                    } else if (nowPlaying == null) {
                        BasicText(
                            text = "Start playing music in any app to see controls here.",
                            style = PhoneType.Body.copy(color = scheme.textSecondary),
                        )
                    } else {
                        BasicText(
                            text = nowPlaying.artist.ifEmpty { nowPlaying.appLabel }.eraCase(prefs.headerEra),
                            style = PhoneType.PanoramaTitle.copy(color = scheme.accent),
                            maxLines = 2,
                        )
                        Spacer(Modifier.height(8.dp))
                        BasicText(
                            text = nowPlaying.title,
                            style = PhoneType.FolderTitle.copy(color = scheme.textPrimary),
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            MetroOutlineChip("⏮ prev", false, { graph.nowPlaying.previous() })
                            MetroOutlineChip(if (nowPlaying.playing) "❚❚ pause" else "▶ play", true, { graph.nowPlaying.playPause() })
                            MetroOutlineChip("⏭ next", false, { graph.nowPlaying.next() })
                        }
                    }
                }

                else -> {
                    if (notifications.isEmpty()) {
                        BasicText("No active notifications.", style = PhoneType.Body.copy(color = scheme.textSecondary))
                    } else {
                        MetroOutlineChip("dismiss all", false, { graph.notifHub.cancelAll() }, Modifier.padding(bottom = 12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (n in notifications) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clickable {
                                                CoreNotificationMapper.openNotification(context, graph.notifHub, n.key)
                                            },
                                    ) {
                                        BasicText("${n.appLabel} · ${n.title}", style = PhoneType.BodyBold.copy(color = scheme.textPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (!prefs.hideNotificationBody && n.text.isNotEmpty()) {
                                            BasicText(n.text, style = PhoneType.Caption.copy(color = scheme.textSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (n.clearable) {
                                        BasicText(
                                            text = "✕",
                                            style = PhoneType.Caption.copy(color = scheme.textMuted),
                                            modifier = Modifier.clickable { graph.notifHub.cancel(n.key) }.padding(6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .border(width = 0.5.dp, color = scheme.divider)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(
                    text = if (nowPlaying != null) "now playing" else "all apps directory",
                    style = PhoneType.Caption.copy(color = scheme.textMuted),
                )
                BasicText(
                    text = if (nowPlaying != null) "${nowPlaying.title} — ${nowPlaying.artist}" else "swipe left or tap →",
                    style = PhoneType.Body.copy(color = scheme.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (nowPlaying != null) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .border(1.8.dp, scheme.textPrimary, CircleShape)
                            .clickable { graph.nowPlaying.playPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        MetroGlyphIcon(
                            if (nowPlaying.playing) MetroGlyph.PAUSE else MetroGlyph.PLAY,
                            tint = scheme.textPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .border(2.dp, scheme.accent, CircleShape)
                        .clickable {
                            graph.sounds.play(UiSound.PANE)
                            onOpenAllApps()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    MetroGlyphIcon(MetroGlyph.ARROW_RIGHT, tint = scheme.accent, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
private fun EditBarButton(glyph: MetroGlyph, label: String, onClick: () -> Unit) {
    val scheme = LocalPhoneColors.current
    Column(
        Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .border(2.dp, scheme.textPrimary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            MetroGlyphIcon(glyph, tint = scheme.textPrimary, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(4.dp))
        BasicText(text = label, style = PhoneType.Caption.copy(color = scheme.textPrimary))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TileCustomizePanel(
    tile: StartTile,
    allowLarge: Boolean,
    appsByKey: Map<AppKey, AppEntry>,
    foldersOnStart: List<StartTile>,
    wallpaperPalette: List<Int>,
    posture: ScreenPosture,
    showFoldColumnSwitch: Boolean,
    onSetSpan: (TileSpan) -> Unit,
    onSetCustomLabel: (String?) -> Unit,
    onToggleShowLabel: () -> Unit,
    onSetCustomAlpha: (Float?) -> Unit,
    onSwitchFoldColumn: () -> Unit,
    onPickAccent: (Int?) -> Unit,
    onToggleGlyph: () -> Unit,
    onToggleLive: () -> Unit,
    onToggleBiometricLock: () -> Unit,
    onCycleFocusTag: () -> Unit,
    onToggleWidgetMonochrome: () -> Unit,
    onWrapInFolder: () -> Unit,
    onMoveIntoFolder: (String) -> Unit,
    onAddAppsToFolder: () -> Unit,
    onDissolveFolder: () -> Unit,
    onDuplicateToOtherScreen: () -> Unit,
    onPickTilePhoto: () -> Unit,
    onClearTilePhoto: () -> Unit,
    onPinShortcutTile: (AppShortcutItem) -> Unit,
    onClosePanel: () -> Unit,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    val appKey = (tile.kind as? TileKind.App)?.appKey
    val appEntry = appKey?.let { appsByKey[it] }
    var draftLabel by remember(tile.id, tile.customLabel) { mutableStateOf(tile.customLabel.orEmpty()) }
    var hexDraft by remember(tile.id) { mutableStateOf("") }
    var showMoreOptions by remember(tile.id) { mutableStateOf(false) }
    var shortcuts by remember(appKey) { mutableStateOf<List<AppShortcutItem>>(emptyList()) }

    LaunchedEffect(appKey) {
        shortcuts = if (appEntry != null && !appEntry.isWorkProfile && !appEntry.isPrivateSpace) {
            withContext(Dispatchers.IO) { graph.catalog.queryShortcuts(appEntry.packageName, limit = 4) }
        } else {
            emptyList()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .background(scheme.canvas),
    ) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(scheme.accent))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val headerName = tile.customLabel ?: appEntry?.label ?: when (val k = tile.kind) {
                is TileKind.LiveFolder -> k.name
                is TileKind.WebBookmark -> k.title
                is TileKind.DirectContact -> k.name
                is TileKind.AppShortcut -> k.label
                is TileKind.SectionHeader -> k.title
                is TileKind.QuickAction -> k.action.label
                is TileKind.Widget -> k.label
                else -> "Tile options"
            }
            Column(Modifier.weight(1f)) {
                BasicText(
                    text = headerName,
                    style = PhoneType.BodyBold.copy(color = scheme.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    text = "Drag the tile directly on Start to move it",
                    style = PhoneType.Caption.copy(color = scheme.textMuted),
                )
            }
            MetroActionButton(text = "Done", primary = true, onClick = onClosePanel)
        }
        MetroHairlineDivider()

        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 1. Clean Tile Size Segmented Control
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText("TILE SIZE", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                val spans = if (tile.kind is TileKind.Widget) {
                    if (allowLarge) listOf(TileSpan.WIDE, TileSpan.LARGE) else listOf(TileSpan.WIDE)
                } else {
                    if (allowLarge) TileSpan.entries else listOf(TileSpan.SMALL, TileSpan.MEDIUM, TileSpan.WIDE)
                }
                MetroSegmentedControl(
                    options = spans.map { it to it.displayName.replaceFirstChar { ch -> ch.uppercase() } },
                    selected = tile.span,
                    onSelect = onSetSpan,
                )
            }

            // 2. Clean Grouped Quick Toggles with Real Animated WP 8.1 Switches
            MetroSettingsCard {
                TileSheetToggleRow(
                    label = "Show tile name",
                    checked = tile.showLabel,
                    onToggle = onToggleShowLabel,
                )
                if (tile.kind is TileKind.App) {
                    MetroHairlineDivider()
                    TileSheetToggleRow(
                        label = "Use full-color app icon",
                        subtitle = "Off uses a monochrome icon when supported",
                        checked = tile.iconStyle == TileIconStyle.FULL_ICON,
                        onToggle = onToggleGlyph,
                    )
                }
                if (tile.kind is TileKind.Widget) {
                    MetroHairlineDivider()
                    TileSheetToggleRow(
                        label = "Monochrome widget style",
                        checked = tile.widgetMonochrome,
                        onToggle = onToggleWidgetMonochrome,
                    )
                }
                MetroHairlineDivider()
                TileSheetToggleRow(
                    label = "Live updates & flips",
                    checked = tile.liveEnabled,
                    onToggle = onToggleLive,
                )
                MetroHairlineDivider()
                TileSheetToggleRow(
                    label = "Lock with fingerprint or PIN",
                    subtitle = "Hides notification previews and requires unlock",
                    checked = tile.biometricLocked,
                    onToggle = onToggleBiometricLock,
                )
            }

            // 3. Tile Background Style
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText("TILE BACKGROUND", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                val styleOptions = buildList<Pair<Int?, String>> {
                    add(null to "Default")
                    if (tile.kind is TileKind.App) add(StartTile.BRAND_COLOR_SENTINEL to "App color")
                    add(StartTile.TRANSPARENT_GLASS_SENTINEL to "Glass")
                    add(StartTile.SURFACE_COLOR_SENTINEL to "Dark card")
                }
                val currentStyleSentinel = when (tile.customAccentArgb) {
                    null, StartTile.BRAND_COLOR_SENTINEL, StartTile.TRANSPARENT_GLASS_SENTINEL, StartTile.SURFACE_COLOR_SENTINEL -> tile.customAccentArgb
                    else -> Int.MIN_VALUE
                }
                MetroSegmentedControl(
                    options = styleOptions,
                    selected = currentStyleSentinel,
                    onSelect = { onPickAccent(it) },
                )
                if (tile.kind !is TileKind.SectionHeader) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MetroActionButton(
                            text = if (tile.customImageVersion > 0) "Change tile photo" else "Set custom photo",
                            onClick = onPickTilePhoto,
                            modifier = Modifier.weight(1f),
                        )
                        if (tile.customImageVersion > 0) {
                            MetroActionButton(text = "Remove photo", onClick = onClearTilePhoto)
                        }
                    }
                }
            }

            // 4. Folder Actions (when inspecting a folder)
            if (tile.kind is TileKind.LiveFolder) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetroActionButton(text = "Add apps", primary = true, onClick = onAddAppsToFolder, modifier = Modifier.weight(1f))
                    MetroActionButton(text = "Unpack folder", onClick = onDissolveFolder)
                }
            }

            // 5. Collapsible Power Options (rename, opacity slider, color swatches, folders, shortcuts)
            MetroSettingsCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showMoreOptions = !showMoreOptions }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        BasicText("More tile options", style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                        BasicText("Rename, custom color, opacity, folders & shortcuts", style = PhoneType.Caption.copy(color = scheme.textMuted))
                    }
                    BasicText(if (showMoreOptions) "▴" else "▾", style = PhoneType.BodyBold.copy(color = scheme.accent))
                }
                if (showMoreOptions) {
                    MetroHairlineDivider()
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (tile.kind is TileKind.App || tile.kind is TileKind.WebBookmark || tile.kind is TileKind.DirectContact || tile.kind is TileKind.AppShortcut || tile.kind is TileKind.SectionHeader) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                BasicText("RENAME TILE", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .background(scheme.canvas)
                                            .border(1.dp, scheme.divider)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        if (draftLabel.isEmpty()) {
                                            BasicText("Custom name", style = PhoneType.Body.copy(color = scheme.textMuted))
                                        }
                                        BasicTextField(
                                            value = draftLabel,
                                            onValueChange = { draftLabel = it },
                                            singleLine = true,
                                            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                            cursorBrush = SolidColor(scheme.accent),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    MetroActionButton(text = "Save", primary = true, onClick = { onSetCustomLabel(draftLabel) })
                                    if (!tile.customLabel.isNullOrEmpty()) {
                                        MetroActionButton(text = "Reset", onClick = {
                                            draftLabel = ""
                                            onSetCustomLabel(null)
                                        })
                                    }
                                }
                            }
                        }

                        // Opacity Slider
                        val effectiveAlpha = tile.customAlpha ?: 1f
                        MetroSliderRow(
                            label = "Tile opacity",
                            valueText = if (tile.customAlpha == null) "Auto" else "${(effectiveAlpha * 100).roundToInt()}%",
                            fraction = effectiveAlpha,
                            onFractionChange = { frac ->
                                val stepped = ((frac * 20).roundToInt() / 20f).coerceIn(0f, 1f)
                                onSetCustomAlpha(if (stepped >= 0.98f) null else stepped)
                            },
                            modifier = Modifier.padding(horizontal = 0.dp),
                        )

                        // Custom Color Swatches + Wallpaper Palette + Hex
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (wallpaperPalette.isNotEmpty()) {
                                BasicText("FROM YOUR WALLPAPER", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (argb in wallpaperPalette) {
                                        Box(
                                            Modifier
                                                .size(34.dp)
                                                .background(Color(argb))
                                                .then(if (tile.customAccentArgb == argb) Modifier.border(2.5.dp, scheme.textPrimary) else Modifier)
                                                .clickable { onPickAccent(argb) },
                                        )
                                    }
                                }
                            }
                            BasicText("CUSTOM TILE COLOR", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (swatch in MetroPalette.StartAccents) {
                                    val argb = swatch.color.toArgb()
                                    Box(
                                        Modifier
                                            .size(34.dp)
                                            .background(swatch.color)
                                            .then(if (tile.customAccentArgb == argb) Modifier.border(2.5.dp, scheme.textPrimary) else Modifier)
                                            .clickable { onPickAccent(argb) },
                                    )
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .background(scheme.canvas)
                                        .border(1.dp, scheme.divider)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    if (hexDraft.isEmpty()) {
                                        BasicText("#RRGGBB (optional)", style = PhoneType.Caption.copy(color = scheme.textMuted))
                                    }
                                    BasicTextField(
                                        value = hexDraft,
                                        onValueChange = { hexDraft = it.take(9) },
                                        singleLine = true,
                                        textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                                        cursorBrush = SolidColor(scheme.accent),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                MetroActionButton(text = "Apply", onClick = {
                                    parseHexColorOrNull(hexDraft)?.let { parsed ->
                                        onPickAccent(parsed)
                                        hexDraft = ""
                                    }
                                })
                            }
                        }

                        // Focus & Foldable Screen Actions
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetroOutlineChip(
                                text = "Focus visibility: ${tile.focusTag.label}",
                                selected = tile.focusTag != TileFocusTag.ALWAYS,
                                onClick = onCycleFocusTag,
                            )
                            if (showFoldColumnSwitch) {
                                MetroOutlineChip(
                                    text = if (tile.foldGroup == 0) "Move to right page" else "Move to left page",
                                    selected = false,
                                    onClick = onSwitchFoldColumn,
                                )
                            }
                            if (tile.kind !is TileKind.Widget) {
                                MetroOutlineChip(
                                    text = if (posture == ScreenPosture.UNFOLDED_INNER) "Copy to folded screen" else "Copy to unfolded screen",
                                    selected = false,
                                    onClick = onDuplicateToOtherScreen,
                                )
                            }
                        }

                        if (tile.kind is TileKind.App) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                BasicText("FOLDERS & APP ACTIONS", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MetroOutlineChip("Put in new folder", selected = false, onClick = onWrapInFolder)
                                    for (folderTile in foldersOnStart) {
                                        val fName = (folderTile.kind as? TileKind.LiveFolder)?.name ?: "folder"
                                        MetroOutlineChip("Add to $fName", selected = false, onClick = { onMoveIntoFolder(folderTile.id) })
                                    }
                                    if (appEntry != null) {
                                        MetroOutlineChip("Android app info", selected = false, onClick = { graph.catalog.openAppInfo(appEntry.key) })
                                    }
                                }
                                if (shortcuts.isNotEmpty()) {
                                    BasicText("APP SHORTCUTS", style = PhoneType.SectionLabel.copy(color = scheme.accent))
                                    for (sc in shortcuts) {
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .background(scheme.canvas)
                                                .border(1.dp, scheme.divider)
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            BasicText(
                                                text = sc.label,
                                                style = PhoneType.Body.copy(color = scheme.textPrimary),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable {
                                                        onClosePanel()
                                                        graph.catalog.launchShortcut(sc)
                                                    },
                                            )
                                            MetroOutlineChip("Pin tile", selected = true, onClick = { onPinShortcutTile(sc) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TileSheetToggleRow(
    label: String,
    checked: Boolean,
    subtitle: String? = null,
    onToggle: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(label, style = PhoneType.Body.copy(color = scheme.textPrimary))
            if (subtitle != null) {
                BasicText(subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted))
            }
        }
        MetroToggleSwitch(checked = checked)
    }
}

internal fun parseHexColorOrNull(raw: String): Int? {
    val clean = raw.trim().removePrefix("#")
    return when (clean.length) {
        6 -> clean.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
        8 -> clean.toLongOrNull(16)?.toInt()
        else -> null
    }
}

@Composable
internal fun MetroOutlineChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    Box(
        modifier
            .background(if (selected) scheme.accent else scheme.surfaceSubtle)
            .border(1.dp, if (selected) scheme.accent else scheme.divider)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp),
    ) {
        BasicText(
            text = text,
            style = (if (selected) PhoneType.BodyBold else PhoneType.Caption).copy(
                color = if (selected) contentOnSurface(scheme.accent) else scheme.textPrimary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InlineLiveFolderView(
    drawer: GridPacker.InlineFolderDrawer,
    unitDp: Dp,
    gapDp: Dp,
    pitchPx: Float,
    prefs: PhonePrefs,
    appsByKey: Map<AppKey, AppEntry>,
    onRename: (String) -> Unit,
    onClose: () -> Unit,
    onLaunchChild: (FolderChild) -> Unit,
    onResizeChild: (FolderChild) -> Unit,
    onExtractChild: (FolderChild) -> Unit,
    onRemoveChild: (FolderChild) -> Unit,
    onMoveChild: (FolderChild, Int) -> Unit,
    onAddApps: () -> Unit,
    onDissolveFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    var editingName by remember(drawer.folderTile.id) { mutableStateOf(false) }
    var draftName by remember(drawer.folderKind.name) { mutableStateOf(drawer.folderKind.name) }
    var selectedChildId by remember(drawer.folderTile.id) { mutableStateOf<String?>(null) }
    val renameFocus = remember { FocusRequester() }

    LaunchedEffect(editingName) {
        if (editingName) renameFocus.requestFocus()
    }

    Box(
        modifier
            .background(scheme.surface.copy(alpha = 0.96f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { selectedChildId = null },
            )
            .padding(bottom = gapDp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val cx = (drawer.pointerCenterUnits * pitchPx - gapDp.toPx() * 0.5f).coerceIn(20f, size.width - 20f)
            val caret = Path().apply {
                moveTo(cx - 14f, size.height)
                lineTo(cx, 0f)
                lineTo(cx + 14f, size.height)
                close()
            }
            drawPath(caret, scheme.accent)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .height(2.dp)
                .background(scheme.accent),
        )

        val headerTitleStyle = if (unitDp < 54.dp) PhoneType.AppListRow else PhoneType.FolderTitle
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, start = 10.dp, end = 10.dp)
                .height((unitDp - 12.dp).coerceAtLeast(28.dp)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (editingName) {
                BasicTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    singleLine = true,
                    textStyle = headerTitleStyle.copy(color = scheme.textPrimary),
                    cursorBrush = SolidColor(scheme.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            editingName = false
                            onRename(draftName)
                        },
                    ),
                    modifier = Modifier.weight(1f).focusRequester(renameFocus),
                )
                MetroOutlineChip(
                    text = "save",
                    selected = true,
                    onClick = {
                        editingName = false
                        onRename(draftName)
                    },
                )
            } else {
                BasicText(
                    text = drawer.folderKind.name.eraCase(prefs.headerEra),
                    style = headerTitleStyle.copy(color = scheme.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { editingName = true },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        text = "+ add",
                        style = PhoneType.Caption.copy(color = scheme.accent),
                        modifier = Modifier.clickable(onClick = onAddApps).padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                    BasicText(
                        text = "rename",
                        style = PhoneType.Caption.copy(color = scheme.textSecondary),
                        modifier = Modifier.clickable { editingName = true }.padding(4.dp),
                    )
                    BasicText(
                        text = "unpack",
                        style = PhoneType.Caption.copy(color = scheme.textMuted),
                        modifier = Modifier.clickable(onClick = onDissolveFolder).padding(4.dp),
                    )
                    Box(
                        Modifier
                            .size(26.dp)
                            .border(1.5.dp, scheme.textSecondary, CircleShape)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        MetroGlyphIcon(MetroGlyph.CLOSE, tint = scheme.textPrimary, modifier = Modifier.size(12.dp))
                    }
                }
            }
        }

        for (placed in drawer.children) {
            val child = placed.child
            val localRow = placed.row - drawer.startRow
            val xPx = (placed.col * pitchPx).roundToInt()
            val yPx = (localRow * pitchPx).roundToInt()
            val wDp = unitDp * placed.colSpan + gapDp * (placed.colSpan - 1)
            val hDp = unitDp * placed.rowSpan + gapDp * (placed.rowSpan - 1)
            val app = appsByKey[child.appKey]
            val isChildSelected = selectedChildId == child.id

            FolderChildTile(
                child = child,
                label = app?.label ?: child.appKey.value.substringAfterLast('.'),
                colSpan = placed.colSpan,
                rowSpan = placed.rowSpan,
                widthDp = wDp,
                heightDp = hDp,
                prefs = prefs,
                selected = isChildSelected,
                onTap = {
                    if (isChildSelected) selectedChildId = null else onLaunchChild(child)
                },
                onLongPress = {
                    selectedChildId = if (isChildSelected) null else child.id
                },
                onResize = { onResizeChild(child) },
                onExtract = {
                    selectedChildId = null
                    onExtractChild(child)
                },
                onRemove = {
                    selectedChildId = null
                    onRemoveChild(child)
                },
                onMoveEarlier = { onMoveChild(child, -1) },
                onMoveLater = { onMoveChild(child, 1) },
                iconLoader = graph.icons,
                modifier = Modifier
                    .offset { IntOffset(xPx, yPx) }
                    .turnstileFeatherItem(
                        itemId = child.id,
                        gridRow = placed.row,
                        gridCol = placed.col,
                        style = prefs.launchTransition,
                    ),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderChildTile(
    child: FolderChild,
    label: String,
    colSpan: Int,
    rowSpan: Int,
    widthDp: Dp,
    heightDp: Dp,
    prefs: PhonePrefs,
    selected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onResize: () -> Unit,
    onExtract: () -> Unit,
    onRemove: () -> Unit,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    iconLoader: app.metro.core.apps.MonochromeIconLoader,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    var icon by remember(child.appKey, prefs.iconPackPackage) { mutableStateOf(iconLoader.peek(child.appKey, 128)) }
    LaunchedEffect(child.appKey, prefs.iconPackPackage) { if (icon == null) icon = iconLoader.load(child.appKey, 128) }
    val isCutoutMode = prefs.wallpaperStyle == WallpaperStyle.WP81_CUTOUT_PARALLAX ||
        prefs.wallpaperStyle == WallpaperStyle.FLUENT_ACRYLIC_CUTOUT
    val cutout = isCutoutMode && icon?.monochromeGlyph != null
    val autoContentColor = if (cutout) Color.White else contentOnSurface(scheme.accent, backdrop = scheme.canvas)
    val contentColor = resolveTileContentColor(prefs.tileTextColor, autoContentColor)
    val isSmall = colSpan == 1 && rowSpan == 1

    Box(modifier.size(widthDp, heightDp)) {
        Box(
            Modifier
                .fillMaxSize()
                .metroTilt(enabled = !selected, colSpan = colSpan, rowSpan = rowSpan, hapticOnPress = prefs.hapticTilt)
                .clipToBounds()
                .wpCutoutTileBackground(enabled = cutout, fallbackColor = scheme.accent)
                .then(if (selected) Modifier.border(2.dp, scheme.textPrimary) else Modifier)
                .combinedClickable(onClick = onTap, onLongClick = onLongPress),
        ) {
            val glyph = icon?.monochromeGlyph
            if (glyph != null) {
                Image(
                    bitmap = glyph,
                    contentDescription = label,
                    colorFilter = ColorFilter.tint(contentColor),
                    modifier = Modifier.align(Alignment.Center).size(if (isSmall) 26.dp else 42.dp),
                )
            } else if (icon != null) {
                Image(
                    bitmap = icon!!.fullIcon,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.align(Alignment.Center).size(if (isSmall) 30.dp else 48.dp),
                )
            }
            if (!isSmall) {
                BasicText(
                    text = label,
                    style = PhoneType.TileLabel.copy(color = contentColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                )
            }
        }
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-5).dp, y = (-5).dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(scheme.textPrimary)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                MetroGlyphIcon(MetroGlyph.CLOSE, tint = scheme.canvas, modifier = Modifier.size(12.dp))
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 5.dp, y = (-5).dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(scheme.textPrimary)
                    .clickable(onClick = onExtract),
                contentAlignment = Alignment.Center,
            ) {
                MetroGlyphIcon(MetroGlyph.PIN, tint = scheme.canvas, modifier = Modifier.size(12.dp))
            }
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-4).dp, y = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(scheme.textPrimary)
                        .clickable(onClick = onMoveEarlier),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("◀", style = PhoneType.Caption.copy(color = scheme.canvas))
                }
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(scheme.textPrimary)
                        .clickable(onClick = onMoveLater),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("▶", style = PhoneType.Caption.copy(color = scheme.canvas))
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 5.dp, y = 5.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(scheme.textPrimary)
                    .clickable(onClick = onResize),
                contentAlignment = Alignment.Center,
            ) {
                MetroGlyphIcon(MetroGlyph.RESIZE, tint = scheme.canvas, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun FolderAppPickerOverlay(
    folderName: String,
    existingKeys: Set<AppKey>,
    allApps: List<AppEntry>,
    onConfirm: (List<AppKey>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.union(WindowInsets.tappableElement).asPaddingValues().calculateBottomPadding()
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<AppKey>()) }
    val candidates = remember(allApps, existingKeys, query) {
        val q = query.trim()
        allApps.filter { it.key !in existingKeys && (q.isEmpty() || it.label.contains(q, ignoreCase = true)) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .zIndex(45f),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(scheme.canvas.copy(alpha = 0.97f))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            ev.changes.forEach { it.consume() }
                        }
                    }
                },
        )
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = topInset + 8.dp, bottom = navBottom + 14.dp, start = 18.dp, end = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = "add to $folderName",
                    style = PhoneType.FolderTitle.copy(color = scheme.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(48.dp)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(32.dp).border(2.dp, scheme.textPrimary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        MetroGlyphIcon(MetroGlyph.CLOSE, tint = scheme.textPrimary, modifier = Modifier.size(15.dp))
                    }
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .border(1.5.dp, scheme.searchBorder)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (query.isEmpty()) {
                    BasicText("Filter apps to add...", style = PhoneType.Body.copy(color = scheme.textMuted))
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                    cursorBrush = SolidColor(scheme.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(candidates, key = { it.key.value }) { app ->
                    val isSel = app.key in selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (isSel) scheme.accent.copy(alpha = 0.22f) else scheme.surface)
                            .border(1.dp, if (isSel) scheme.accent else Color.Transparent)
                            .clickable {
                                selected = if (isSel) selected - app.key else selected + app.key
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            text = app.label,
                            style = PhoneType.Body.copy(color = scheme.textPrimary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        BasicText(
                            text = if (isSel) "✓" else "+",
                            style = PhoneType.BodyBold.copy(color = if (isSel) scheme.accent else scheme.textMuted),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetroOutlineChip(
                    text = "add ${selected.size} app${if (selected.size == 1) "" else "s"}",
                    selected = selected.isNotEmpty(),
                    onClick = { if (selected.isNotEmpty()) onConfirm(selected.toList()) },
                )
                MetroOutlineChip("cancel", selected = false, onClick = onDismiss)
            }
        }
    }
}

private fun handleQuickAction(action: QuickActionType, graph: app.metro.phone.PhoneGraph) {
    when (action) {
        QuickActionType.WIFI -> graph.actions.openWifiPanel()
        QuickActionType.BLUETOOTH -> graph.actions.openBluetooth()
        QuickActionType.TORCH -> graph.actions.toggleTorch()
        QuickActionType.RINGER -> graph.actions.cycleRingerMode()
        QuickActionType.AI_ASSISTANT -> graph.actions.launchAssistant()
        QuickActionType.BRIGHTNESS -> {
            if (!graph.actions.canWriteSettings) {
                graph.actions.requestWriteSettings()
            } else {
                val cur = graph.actions.brightness.value
                val next = when {
                    cur < 0.35f -> 0.60f
                    cur < 0.80f -> 1.0f
                    else -> 0.22f
                }
                graph.actions.setBrightness(next)
            }
        }
        QuickActionType.NOTIFICATIONS -> {
            if (!graph.actions.expandStatusBarNotifications()) {
                graph.actions.expandStatusBarQuickSettings()
            }
        }
        QuickActionType.SETTINGS -> graph.actions.openAndroidSettings()
    }
}
