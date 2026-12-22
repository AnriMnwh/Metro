package app.metro.launcher.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEffect
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.NavState
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.Pane
import app.metro.launcher.core.Screen
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.TouchModeEffect
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.collection.AppMenuFlyout
import app.metro.launcher.ui.collection.CollectionScreen
import app.metro.launcher.ui.components.BackgroundLayer
import app.metro.launcher.ui.components.LaunchZoomHost
import app.metro.launcher.ui.components.LaunchZoomState
import app.metro.launcher.ui.dashboard.ChromeState
import app.metro.launcher.ui.dashboard.DashboardScreen
import app.metro.launcher.ui.dashboard.PaneSpec
import app.metro.launcher.ui.guide.BackgroundBrowser
import app.metro.launcher.ui.guide.GuideFlyout
import app.metro.launcher.ui.guide.LauncherSettingsFlyout
import app.metro.launcher.ui.guide.LauncherSettingsFlyoutAt
import app.metro.launcher.ui.guide.NotificationCenterFlyout
import app.metro.launcher.ui.guide.SettingsPage
import app.metro.launcher.ui.guide.SetupWizard
import app.metro.launcher.ui.online.LanSetupScreen
import app.metro.launcher.ui.snap.SnapPicker
import app.metro.launcher.ui.switcher.AppSwitcherOverlay
import app.metro.launcher.ui.theme.Metro
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The launcher's root: background, the dashboard (always composed), "Games & apps" on top of it, the overlay
 * stack, and the launch zoom above everything. Back and VIEW/Y are handled here; [nav] changes only via [onEvent].
 * The root reads [nav] only through derived state (effect, screen, overlays), so a pane change recomposes the dashboard
 * alone, not the root and the pane lists it builds. Key handlers decide against [liveNav], the state with every
 * dispatched event applied: two keys can arrive before the next recomposition (B then Select must reopen the Guide,
 * not close it again). [prefs] is read only by the backdrop, the chrome and the first-run check, so a dim or opacity
 * change recomposes nothing else. [onDashboardReady] reports whether Home has content (the dashboard is then fully
 * drawn on its next frame).
 */
@Composable
fun MetroRoot(
    nav: State<NavState>,
    liveNav: () -> NavState,
    prefs: () -> LauncherPrefs,
    zoom: LaunchZoomState,
    onEvent: (NavEvent) -> Unit,
    onDashboardReady: (Boolean) -> Unit = {},
) {
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val view = LocalView.current
    val emit by rememberUpdatedState(onEvent)
    val live by rememberUpdatedState(liveNav)
    val overlayFocus = remember { FocusRequester() }
    val collectionFocus = remember { FocusRequester() }
    val focusIn = remember { FocusPlaces() }
    val layers = remember { OverlayLayers() }

    // Touch clears focus. The first D-pad press after it gives focus to the window's first focusable (the top bar,
    // even under a flyout); the screens' focus memories restore themselves, and the top overlay is restored here.
    TouchModeEffect { inTouchMode ->
        if (!inTouchMode) {
            FocusQuiet.hush()
            view.post {
                if (nav.value.overlays.isNotEmpty()) {
                    FocusQuiet.hush()
                    runCatching { overlayFocus.requestFocus(FocusDirection.Enter) }
                }
            }
        }
    }

    // Never lets the system finish the launcher. The wizard handles B itself (one step back), so Back leaves it alone.
    BackHandler {
        if (live().overlays.lastOrNull() != Overlay.Setup) emit(NavEvent.Back)
    }

    // The activity composes this only once the prefs have been read, so the wizard never flashes for a set-up user.
    LaunchedEffect(Unit) {
        if (!prefs().setupDone) emit(NavEvent.Open(Overlay.Setup))
    }

    val effect by remember(nav) { derivedStateOf { nav.value.effect } }
    LaunchedEffect(effect) {
        if (effect == NavEffect.LaunchPreviousApp) {
            if (prefs().doubleHomeOpensSwitcher) {
                emit(NavEvent.Open(Overlay.AppSwitcher))
            } else {
                launchPreviousApp(graph, context)
            }
            emit(NavEvent.EffectConsumed)
        }
    }

    val panes = rememberDashboardPanes(emit)
    val chrome = rememberChromeState(prefs, emit)
    val dashboardReady = panes.any { it.pane == Pane.HOME }
    val reportReady by rememberUpdatedState(onDashboardReady)
    LaunchedEffect(dashboardReady) { reportReady(dashboardReady) }

    val collection by remember(nav) { derivedStateOf { nav.value.screen == Screen.COLLECTION } }
    // Opening the collection starts at its defaults; staying open across a DEEP rebuild keeps its view state.
    val ui = LocalUiMemory.current
    if (collection != ui.collectionOpen) {
        if (collection) ui.collection = CollectionMemory()
        ui.collectionOpen = collection
    }
    val overlays by remember(nav) { derivedStateOf { nav.value.overlays } }
    val settingsOpen = Overlay.LauncherSettings in overlays || Overlay.OnlineSettings in overlays
    if (settingsOpen != ui.settingsOpen) {
        if (settingsOpen) ui.settings = SettingsMemory()
        ui.settingsOpen = settingsOpen
    }
    val slidePx = with(LocalDensity.current) { Metro.Motion.ScreenSlide.toPx() }
    val dashboardShown by animateFloatAsState(
        targetValue = if (collection) 0f else 1f,
        animationSpec = tween(Metro.Motion.ScreenFadeMs, easing = Metro.Motion.Standard),
        label = "dashboard",
    )
    // Fully faded out under the collection, the dashboard leaves the semantics tree: accessibility must not read
    // what is not shown, and with any service enabled (the RP6 ships one) every scrolled collection frame otherwise
    // recomputes the uncovered-node map over the hidden dashboard's tiles too.
    val dashboardHidden by remember { derivedStateOf { dashboardShown == 0f } }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { zoom.isLaunching }
            .padInput { action ->
                when (action) {
                    PadAction.VIEW, PadAction.Y -> {
                        when (live().overlays.lastOrNull()) {
                            Overlay.Setup -> Unit
                            Overlay.Guide -> emit(NavEvent.CloseOverlay)
                            else -> emit(NavEvent.Open(Overlay.Guide))
                        }
                        true
                    }
                    else -> false
                }
            },
    ) {
        RootBackground(prefs, graph.backgrounds.file)

        // Kept composed under the collection so its focus memory and entrance animation survive the round trip.
        // When the focused element disappears (a tile hidden or uninstalled from a flyout), the window hands focus
        // to its first focusable: the covered dashboard's top bar. Send it back to the layer the user sees.
        DashboardLayer(
            nav = nav,
            onEvent = emit,
            panes = panes,
            chrome = chrome,
            modifier = Modifier
                .then(if (dashboardHidden) Modifier.clearAndSetSemantics {} else Modifier)
                .graphicsLayer {
                    alpha = dashboardShown
                    translationX = -slidePx * (1f - dashboardShown)
                }
                .onFocusChanged {
                    val gained = it.hasFocus && !focusIn.dashboard
                    focusIn.dashboard = it.hasFocus
                    val covered = nav.value.overlays.isNotEmpty() || nav.value.screen == Screen.COLLECTION
                    if (gained && covered) {
                        view.post {
                            // The layer may have placed focus itself meanwhile (a menu page switch): rescue only
                            // while focus is still stranded on the covered dashboard.
                            if (!focusIn.dashboard) return@post
                            val n = nav.value
                            FocusQuiet.hush()
                            when {
                                n.overlays.isNotEmpty() -> runCatching { overlayFocus.requestFocus(FocusDirection.Enter) }
                                n.screen == Screen.COLLECTION && !focusIn.collection ->
                                    runCatching { collectionFocus.requestFocus(FocusDirection.Enter) }
                            }
                        }
                    }
                },
        )

        AnimatedVisibility(
            visible = collection,
            enter = fadeIn(tween(Metro.Motion.ScreenFadeMs, easing = Metro.Motion.Standard)) +
                slideInHorizontally(tween(Metro.Motion.ScreenSlideMs, easing = Metro.Motion.Standard)) { slidePx.toInt() },
            exit = fadeOut(tween(Metro.Motion.ScreenFadeMs, easing = Metro.Motion.Standard)) +
                slideOutHorizontally(tween(Metro.Motion.ScreenSlideMs, easing = Metro.Motion.Standard)) { slidePx.toInt() },
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().blockTouchesBelow())
                CollectionScreen(
                    onEvent = emit,
                    // D-pad must not wander onto the hidden dashboard; programmatic focus (flyouts) still may.
                    modifier = Modifier
                        .focusRequester(collectionFocus)
                        .onFocusChanged { focusIn.collection = it.hasFocus }
                        .focusProperties { onExit = { if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange() } }
                        .focusGroup(),
                    active = overlays.isEmpty(),
                )
            }
        }

        // Open overlays, then the ones just closed, still composed (not visible) while they slide out.
        val open = layers.track(overlays)
        (open + layers.closing).forEachIndexed { index, overlay ->
            key(overlay) {
                val isOpen = index < open.size
                if (!isOpen) {
                    LaunchedEffect(Unit) {
                        delay(Metro.Motion.FlyoutOutMs.toLong())
                        layers.closing.remove(overlay)
                    }
                }
                val top = index == open.lastIndex
                Box(Modifier.then(if (top) Modifier.focusRequester(overlayFocus) else Modifier).focusGroup()) {
                    OverlayContent(overlay, isOpen, top, emit)
                }
            }
        }

        LaunchZoomHost(zoom) { graph.apps.launch(it) }
    }
}

/** Reads [nav] in its own scope: pane changes and Home presses recompose the dashboard, not the root. */
@Composable
private fun DashboardLayer(
    nav: State<NavState>,
    onEvent: (NavEvent) -> Unit,
    panes: List<PaneSpec>,
    chrome: ChromeState,
    modifier: Modifier,
) = DashboardScreen(nav.value, onEvent, modifier, panes, chrome)

/** Reads the prefs in its own scope, so changing the background or its dim recomposes only this layer. */
@Composable
private fun RootBackground(prefs: () -> LauncherPrefs, file: File) = BackgroundLayer(prefs(), file)

/**
 * Tracks overlays removed from the stack so they stay composed with `visible = false` for their slide-out; the host
 * drops each from [closing] once [Metro.Motion.FlyoutOutMs] has passed. An overlay opened again leaves [closing].
 * The wizard has no exit animation and is never kept.
 */
private class OverlayLayers {
    private var shown: List<Overlay> = emptyList()
    val closing = mutableStateListOf<Overlay>()

    /** Call with each stack during composition, so a removed layer never misses a frame; returns [current]. */
    fun track(current: List<Overlay>): List<Overlay> {
        if (current != shown) {
            closing.removeAll(current)
            shown.filterTo(closing) { it !in current && it != Overlay.Setup && it !in closing }
            shown = current
        }
        return current
    }
}

@Composable
private fun OverlayContent(overlay: Overlay, visible: Boolean, isTop: Boolean, onEvent: (NavEvent) -> Unit) {
    when (overlay) {
        is Overlay.AppMenu -> AppMenuFlyout(overlay.key, visible, onEvent)
        Overlay.Guide -> GuideFlyout(visible, onEvent)
        Overlay.NotificationCenter -> NotificationCenterFlyout(visible, onEvent)
        Overlay.LauncherSettings -> LauncherSettingsFlyout(visible, onEvent)
        Overlay.OnlineSettings -> LauncherSettingsFlyoutAt(SettingsPage.ONLINE, visible, onEvent)
        // Its HTTP server runs while the screen is on top only: another overlay covering it stops the server.
        Overlay.LanSetup -> LanSetupScreen(visible, isTop, onEvent)
        Overlay.BackgroundBrowser -> BackgroundBrowser(visible, onEvent)
        // The wizard is full screen: place touch-catcher as a sibling behind it so real finger touches never cancel buttons!
        Overlay.Setup -> Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().blockTouchesBelow())
            SetupWizard(onEvent)
        }
        Overlay.SnapPicker -> SnapPicker(visible, onEvent)
        Overlay.AppSwitcher -> AppSwitcherOverlay(visible, onEvent)
    }
}

/** Claims and consumes every pointer hit inside its bounds, so siblings drawn below never receive touches. */
private fun Modifier.blockTouchesBelow(): Modifier =
    pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }

/** Where focus currently is, for the focus guard; not state, so updates never recompose. */
private class FocusPlaces {
    var dashboard = false
    var collection = false
}

/**
 * Double Home: the app in front before Metro (usage access), else the newest launch Metro recorded. A package with
 * no known launcher entry is started through its launch intent.
 */
private suspend fun launchPreviousApp(graph: AppGraph, context: Context) {
    withTimeoutOrNull(1_500L) { graph.apps.settled.first { it } }
    val apps = graph.apps.apps.value
    val recents = graph.library.recents.first()
    val previous = graph.usage.lastForegroundApp(excludingPackage = context.packageName)
    val running = previous?.let { graph.roms.running(it)?.key }
    val entry = app.metro.launcher.core.resolvePreviousAppEntry(apps, recents, previous, running)
    if (entry != null && graph.apps.launch(entry.key)) return
    if (previous != null) {
        val intent = context.packageManager.getLaunchIntentForPackage(previous) ?: return
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
