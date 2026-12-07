package app.metro.launcher.ui.dashboard

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.NavState
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.Pane
import app.metro.launcher.core.Screen
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.FocusReturn
import app.metro.launcher.input.padInput
import app.metro.launcher.input.rememberFocusMemory
import app.metro.launcher.ui.components.LocalPaneNear
import app.metro.launcher.ui.components.LocalStripScroll
import app.metro.launcher.ui.components.PivotHeader
import app.metro.launcher.ui.components.burnInShift
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.unified.LocalUnifiedBridge
import app.metro.launcher.ui.theme.marginEnd
import app.metro.launcher.ui.theme.marginStart
import app.metro.launcher.ui.LocalUiMemory
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The dashboard: chrome, Title-case pivot and one horizontally scrolling strip of focus-group [panes] (sorted into
 * strip order; each with its own focus memory). D-pad focus crosses panes geometrically; entering a pane emits
 * [NavEvent.PaneFocused] and slides it to its anchor, and a focused item in a wide pane is kept between x=99 and
 * x=1860. A change of [NavState.pane] from outside (L1/R1, Back, a pivot tap) moves focus into that pane, and a change
 * of [NavState.homeFocusEpoch] focuses Home's entry (the hero). The shown pane list is reported with
 * [NavEvent.PanesChanged]; nothing is focusable until a Home pane is present.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DashboardScreen(
    nav: NavState,
    onEvent: (NavEvent) -> Unit,
    modifier: Modifier = Modifier,
    panes: List<PaneSpec> = rememberCorePanes(onEvent),
    chrome: ChromeState = ChromeState(),
) {
    val graph = LocalAppGraph.current
    val emit by rememberUpdatedState(onEvent)
    val specs = remember(panes) { panes.sortedBy { it.pane.ordinal } }
    val paneList = remember(specs) { specs.map { it.pane } }
    val ready = Pane.HOME in paneList
    // Until the reducer has caught up with a removed pane, show Home rather than nothing.
    val current = if (nav.pane in paneList) nav.pane else Pane.HOME
    val specsState = rememberUpdatedState(specs)

    LaunchedEffect(paneList, nav.panes) {
        if (ready && paneList != nav.panes) emit(NavEvent.PanesChanged(paneList))
    }

    val liveHubOpen = LocalUnifiedBridge.current?.isLiveHubOpen == true
    val navActive = nav.screen == Screen.DASHBOARD && nav.overlays.isEmpty() && !liveHubOpen
    // Seeded with the current epoch: a rebuilt composition (DEEP, recreation) restores nav's pane instead of treating
    // the epoch as a new Home press.
    val tracker = remember { FocusTracker(nav.homeFocusEpoch) }
    val hosts = remember { HashMap<Pane, PaneHost>() }
    val focusedItem = remember { mutableStateOf<FocusedItem?>(null) }
    val currentPane by rememberUpdatedState(current)
    val navActiveNow by rememberUpdatedState(navActive)
    val view = LocalView.current
    val inputModes = LocalInputModeManager.current
    // The stagger plays on the first show only; after a DEEP rebuild the held first frame is the finished layout.
    val uiMemory = LocalUiMemory.current
    val entrance = rememberEntrance(play = ready, startAtEnd = uiMemory.dashboardShown)
    LaunchedEffect(ready) { if (ready) uiMemory.dashboardShown = true }

    fun enterPane(pane: Pane) {
        val host = hosts[pane] ?: return
        val spec = specsState.value.firstOrNull { it.pane == pane } ?: return
        inputModes.requestInputMode(InputMode.Keyboard)
        if (!host.memory.restore()) {
            // Remembered even if the request fails (touch mode), so the first D-pad press restores it.
            host.memory.onFocused(spec.entryKey)
            FocusQuiet.hush()
            host.memory.requester(spec.entryKey).tryFocus()
        }
    }

    fun paneModifier(spec: PaneSpec): Modifier = Modifier
        .width(spec.width)
        .fillMaxHeight()
        .onFocusChanged {
            val pane = spec.pane
            val lost = tracker.paneFocused[pane.ordinal] && !it.hasFocus
            tracker.paneFocused[pane.ordinal] = it.hasFocus
            if (it.hasFocus && currentPane != pane) emit(NavEvent.PaneFocused(pane))
            // Lost outside key handling: the focused tile vanished (uninstalled, hidden, pruned) and the window handed
            // focus to its first focusable, the chrome. Stay in the pane instead. A key moving focus out is a choice.
            if (lost && pane == currentPane && navActiveNow && !view.isInTouchMode && !tracker.keyDispatching) {
                view.post { if (!tracker.paneFocused[pane.ordinal] && navActiveNow && currentPane == pane) enterPane(pane) }
            }
        }
        .focusGroup()

    LaunchedEffect(current) {
        val previous = tracker.lastPane
        tracker.lastPane = current
        if (previous != null && previous != current) graph.sounds.play(UiSound.PANE)
    }

    val openNotifications: () -> Unit = {
        if (graph.notifications.hasAccess) emit(NavEvent.Open(Overlay.NotificationCenter))
        else graph.device.expandNotifications()
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onPreviewKeyEvent {
                // Focus changes caused by this key happen synchronously inside its dispatch, before the post runs.
                tracker.keyDispatching = true
                view.post { tracker.keyDispatching = false }
                false
            }
            .padInput { action ->
                val delta = when (action) {
                    PadAction.LB -> -1
                    PadAction.RB -> 1
                    else -> return@padInput false
                }
                if (paneList.indexOf(current) + delta in paneList.indices) emit(NavEvent.ShiftPane(delta))
                true
            }
            .onFocusChanged { tracker.anyFocused = it.hasFocus }
            .focusGroup(),
    ) {
        val d = Metro.Dimens
        val safe = LocalSafeInsets.current
        val leftMargin = safe.marginStart(d.LeftMargin)
        val rightInset = safe.marginEnd(d.KeepInViewRightInset)
        val widths = remember(specs) { specs.map { it.width.value } }
        val titles = remember(specs) { specs.map { it.title } }
        val geometry = DashGeometry(
            viewport = maxWidth.value,
            widths = widths,
            margin = leftMargin.value,
            gap = d.SectionGap.value,
            keepRightInset = rightInset.value,
        )
        val density = LocalDensity.current
        val geometryState = rememberUpdatedState(geometry)

        /** Scroll target in px for [pane], keeping the focused item in view when it belongs to that pane. */
        fun targetPx(pane: Pane, item: FocusedItem?): Int {
            val index = specsState.value.indexOfFirst { it.pane == pane }
            val g = geometryState.value
            val dp = if (item != null && item.pane == pane) g.target(index, item.left, item.right) else g.anchor(index)
            return with(density) { dp.dp.roundToPx() }
        }

        // Starts at the current pane's target so the first frame (and previews) already show it. The strip is moved
        // by a layer translation rather than horizontalScroll: horizontalScroll publishes a scroll-range semantics
        // node, and with any accessibility service enabled (the RP6 ships one, com.rp.gameassistant) Compose then
        // rebuilds the whole uncovered-semantics map on every scrolled frame, which made pane slides miss vsyncs.
        // The value is never clamped to a content width, so a snap made before the panes load needs no re-apply.
        val scroll = rememberScrollState(initial = remember { targetPx(current, null) })
        // A pane change slides (350 ms), a focus move inside a pane follows (250 ms), layout changes snap.
        LaunchedEffect(scroll, density) {
            var last: ScrollTarget? = null
            snapshotFlow {
                val pane = currentPane
                val item = focusedItem.value?.takeIf { it.pane == pane }
                ScrollTarget(pane, item, targetPx(pane, item))
            }.collectLatest { target ->
                val previous = last
                last = target
                when {
                    previous == null -> scroll.scrollTo(target.px)
                    previous.pane != target.pane -> scroll.animateScrollTo(target.px, paneSlideSpec)
                    previous.item != target.item -> scroll.animateScrollTo(target.px, inPaneSpec)
                    else -> scroll.scrollTo(target.px)
                }
            }
        }
        // A touch swipe settles on a pane: the next one in the fling direction, or the nearest when released slowly.
        val settle = remember(scroll, density) {
            object : FlingBehavior {
                override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                    val x = with(density) { scroll.value.toDp().value }
                    val direction = when {
                        initialVelocity > FLING_VELOCITY -> 1
                        initialVelocity < -FLING_VELOCITY -> -1
                        else -> 0
                    }
                    val pane = specsState.value.getOrNull(geometryState.value.settle(x, direction))?.pane ?: return 0f
                    if (pane != currentPane) {
                        emit(NavEvent.PaneFocused(pane))
                    } else {
                        var done = 0f
                        val to = targetPx(pane, focusedItem.value)
                        animate(0f, (to - scroll.value).toFloat(), animationSpec = paneSlideSpec) { v, _ ->
                            done += scrollBy(v - done)
                        }
                    }
                    return 0f
                }
            }
        }

        val currentIndex = paneList.indexOf(current).coerceAtLeast(0)
        CompositionLocalProvider(LocalBringIntoViewSpec provides NoBringIntoView, LocalStripScroll provides scroll) {
            Row(
                Modifier.fillMaxSize()
                    .scrollable(scroll, Orientation.Horizontal, reverseDirection = true, flingBehavior = settle)
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .graphicsLayer { translationX = -scroll.value.toFloat() },
            ) {
                Spacer(Modifier.width(leftMargin))
                specs.forEachIndexed { i, spec ->
                    if (i > 0) Spacer(Modifier.width(d.SectionGap))
                    key(spec.pane) {
                        val pane = spec.pane
                        val memory = rememberFocusMemory(navActive && current == pane)
                        val host = remember(memory, entrance) {
                            PaneHost(memory, { emit(it) }, entrance) { left, right ->
                                focusedItem.value = FocusedItem(pane, left, right)
                            }
                        }
                        DisposableEffect(host) {
                            hosts[pane] = host
                            onDispose { if (hosts[pane] === host) hosts.remove(pane) }
                        }
                        // Remembered so a pane change (which recomposes this strip) hands every pane the same
                        // arguments and its content skips; the modifier reads nav through updated state.
                        val paneMod = remember(spec) { paneModifier(spec) }
                        val near = kotlin.math.abs(i - currentIndex) <= 1
                        CompositionLocalProvider(LocalPaneNear provides near) {
                            spec.content(host, paneMod)
                        }
                    }
                }
                Spacer(Modifier.width(geometry.trailing.dp))
            }
        }

        PivotHeader(
            titles = titles,
            selectedIndex = paneList.indexOf(current),
            modifier = Modifier.offset(leftMargin, d.PivotTop).burnInShift().testTag(TAG_PIVOT),
            onSelect = { emit(NavEvent.PaneFocused(specs[it].pane)) },
        )
        fun currentPaneDownTarget(): FocusRequester {
            val pane = currentPane
            val host = hosts[pane] ?: return FocusRequester.Default
            val entryKey = specsState.value.firstOrNull { it.pane == pane }?.entryKey
            return host.memory.activeRequester(entryKey) ?: FocusRequester.Default
        }

        Box(Modifier.fillMaxSize().burnInShift()) {
            Chrome(chrome, onNotifications = openNotifications, downTarget = ::currentPaneDownTarget)
        }

        // Focus effects live in this subcomposition so the panes they focus are attached when they start.
        // They move focus to follow nav: Home's entry on a new epoch, the pane's remembered element on an outside pane
        // change, and back into the dashboard when it is uncovered with nothing focused (e.g. the tile was unpinned).
        LaunchedEffect(current, nav.homeFocusEpoch, ready, navActive) {
            if (!navActive) {
                if (tracker.wasActive) tracker.paneHadFocus = tracker.paneFocused[current.ordinal]
                tracker.wasActive = false
                return@LaunchedEffect
            }
            if (!ready) return@LaunchedEffect
            val uncovered = !tracker.wasActive
            tracker.wasActive = true
            // Let a closing flyout hand focus back first, so a request here is not undone by it. The wait ends when
            // every captured focus return has run; the timeout only guards a layer that never runs its return.
            if (uncovered) {
                withTimeoutOrNull(UNCOVER_RETURN_TIMEOUT_MS) { FocusReturn.pending.first { it == 0 } }
                withFrameNanos { } // let the returned focus reach the trackers
            }
            when {
                tracker.handledEpoch != nav.homeFocusEpoch -> {
                    tracker.handledEpoch = nav.homeFocusEpoch
                    val home = hosts[Pane.HOME]
                    val entry = specsState.value.firstOrNull { it.pane == Pane.HOME }?.entryKey
                    if (home != null && entry != null) {
                        home.memory.onFocused(entry)
                        FocusQuiet.hush()
                        home.memory.requester(entry).tryFocus()
                    }
                }
                // When the returned-to tile is gone (unpinned), Compose hands focus to the first focusable, the chrome;
                // so a pane that had focus when covered must have it again, not just "anything".
                uncovered -> if (!tracker.anyFocused || tracker.paneHadFocus && !tracker.paneFocused[current.ordinal]) {
                    enterPane(current)
                }
                !tracker.paneFocused[current.ordinal] -> enterPane(current)
            }
        }

        // A fresh composition (cold start, a DEEP rebuild) starts with nothing focused, so the first D-pad press would
        // only put focus on the window's first element. Focus the current pane's entry once instead.
        val firstFocus = remember { BooleanArray(1) }
        LaunchedEffect(ready, navActive) {
            if (!ready || !navActive || firstFocus[0]) return@LaunchedEffect
            withFrameNanos { }
            firstFocus[0] = true
            if (!tracker.anyFocused) enterPane(current)
        }

        // The item last focused in this pane now is its entry (an app launched from the recents row became the hero):
        // follow it there.
        val entryKey = specs.firstOrNull { it.pane == current }?.entryKey
        LaunchedEffect(entryKey) {
            val host = hosts[current] ?: return@LaunchedEffect
            if (entryKey != null && navActive && tracker.paneFocused[current.ordinal] && host.memory.lastKey == entryKey) {
                FocusQuiet.hush()
                host.memory.requester(entryKey).tryFocus()
            }
        }
    }
}

/** The focused item's pane-local horizontal extent, reported through [PaneHost]. */
private data class FocusedItem(val pane: Pane, val left: Float, val right: Float)

private data class ScrollTarget(val pane: Pane, val item: FocusedItem?, val px: Int)

/** Focus-related bookkeeping that must not trigger recomposition. [handledEpoch]: the last applied homeFocusEpoch. */
private class FocusTracker(var handledEpoch: Int) {
    val paneFocused = BooleanArray(Pane.entries.size)
    var anyFocused = false
    var wasActive = true
    var paneHadFocus = false
    var lastPane: Pane? = null
    var keyDispatching = false
}

/** Focus moves never scroll by themselves; the dashboard scrolls to pane anchors and focused items instead. */
@OptIn(ExperimentalFoundationApi::class)
private val NoBringIntoView = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

private fun FocusRequester.tryFocus(): Boolean =
    runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)

internal const val TAG_PIVOT = "pivot"
private const val UNCOVER_RETURN_TIMEOUT_MS = 300L
private const val FLING_VELOCITY = 1000f
private val paneSlideSpec = tween<Float>(Metro.Motion.PaneSlideMs, easing = Metro.Motion.Standard)
private val inPaneSpec = tween<Float>(Metro.Motion.InPaneScrollMs, easing = Metro.Motion.Standard)

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun DashboardScreenPreview() = PreviewHost {
    DashboardScreen(nav = NavState(), onEvent = {})
}
