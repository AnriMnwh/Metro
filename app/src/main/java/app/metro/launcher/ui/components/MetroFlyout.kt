package app.metro.launcher.ui.components

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.FocusReturn
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro

/**
 * Right-docked, full-height panel in the context-menu style (menu panel colour and title block, menu-width rows) over
 * the menu scrim. Focus, Back and dismissal behave as described on [MetroLayer]. Animates in on first composition with
 * visible = true, and out when [visible] turns false; removing it from composition skips the exit animation.
 */
@Composable
fun MetroFlyout(
    title: String,
    visible: Boolean,
    onDismiss: () -> Unit,
    returnFocus: Boolean = true,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val spec = Metro.Motion.Standard
    MetroLayer(
        visible = visible,
        onDismiss = onDismiss,
        returnFocus = returnFocus,
        scrim = Metro.Colors.MenuScrim,
        scrimInMs = Metro.Motion.FlyoutInMs,
        scrimOutMs = Metro.Motion.FlyoutOutMs,
        enter = slideInHorizontally(tween(Metro.Motion.FlyoutInMs, easing = spec)) { it },
        exit = slideOutHorizontally(tween(Metro.Motion.FlyoutOutMs, easing = spec)) { it },
        alignment = Alignment.CenterEnd,
    ) { layer ->
        val oled = LocalOled.current
        val safe = LocalSafeInsets.current
        Column(
            Modifier
                .width(Metro.Dimens.MenuWidth + safe.end)
                .fillMaxHeight()
                .background(if (oled) Metro.Colors.Background else Metro.Colors.MenuPanel)
                // OLED: pure black, so a 1 px line marks the panel's edge.
                .then(if (oled) Modifier.drawBehind { drawRect(OledSeparator, size = Size(1.dp.toPx(), size.height)) } else Modifier)
                .then(layer)
                .padding(end = safe.end),
        ) {
            MenuTitleBlock(title)
            Column(Modifier.weight(1f).imePadding().verticalScroll(scrollState).padding(bottom = Metro.Dimens.MenuInset), content = content)
        }
    }
}

/**
 * A modal layer: a full-screen [scrim] (tap → [onDismiss]) and a panel placed at [alignment]. [panel] must apply the
 * modifier it receives to its root; that modifier makes the panel a focus trap (D-pad cannot leave it; programmatic
 * requestFocus still can, e.g. a layer opened from this one), sends Back/B to [onDismiss] with the BACK sound, and
 * keeps taps on the panel from reaching the scrim. On open focus enters the panel; on close it returns to whatever
 * was focused when it opened, unless [returnFocus] is false (a layer in another window, such as the in-game overlay,
 * must not capture or restore the launcher window's focus). Shared by [MetroFlyout], [MetroMenu] and the
 * notifications panel.
 */
@Composable
internal fun MetroLayer(
    visible: Boolean,
    onDismiss: () -> Unit,
    scrim: Color,
    scrimInMs: Int,
    scrimOutMs: Int,
    enter: EnterTransition,
    exit: ExitTransition,
    alignment: Alignment,
    returnFocus: Boolean = true,
    panel: @Composable (layer: Modifier) -> Unit,
) {
    val sounds = LocalAppGraph.current.sounds
    val inspection = LocalInspectionMode.current
    val dismiss by rememberUpdatedState(onDismiss)
    val isVisible by rememberUpdatedState(visible)
    val session = remember { LayerSession() }
    val entry = remember { FocusRequester() }
    val inputModes = LocalInputModeManager.current
    // Starts hidden so the first composition animates in; previews render it already shown.
    val transition = remember { MutableTransitionState(inspection) }
    transition.targetState = visible

    LaunchedEffect(visible) {
        if (visible) {
            session.open(if (returnFocus) FocusReturn.capture() else null)
            // The platform refuses a focus request while the window is in touch mode and the ComposeView itself is
            // not focused, which is the state after a tap opened this layer. Asking for keyboard mode focuses the
            // view first (requestFocusFromTouch), so the panel really takes focus and the first D-pad press after
            // a tap moves focus instead of only putting it on one element.
            inputModes.requestInputMode(InputMode.Keyboard)
            sounds.play(UiSound.FLYOUT_OPEN)
            // On every open, not only the first composition: reopened during its exit, the panel's content is
            // still composed (the exit just reverses), so nothing else would pull focus back in.
            withFrameNanos { }
            FocusQuiet.hush()
            runCatching { entry.requestFocus(FocusDirection.Enter) }
        } else if (session.isOpen) {
            if (!session.closedByBack()) sounds.play(UiSound.FLYOUT_CLOSE)
            session.close()?.run()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Removed while still shown: restore after the removal has been applied.
            if (session.isOpen) {
                if (!session.closedByBack()) sounds.play(UiSound.FLYOUT_CLOSE)
                session.close()?.let { ticket -> Handler(Looper.getMainLooper()).post { ticket.run() } }
            }
        }
    }

    val layer = Modifier
        // Taps on empty panel space must not reach the scrim.
        .pointerInput(Unit) { detectTapGestures { } }
        .padInput { action ->
            if (action == PadAction.BACK && isVisible) {
                session.backPressed()
                sounds.play(UiSound.BACK)
                dismiss()
                true
            } else {
                false
            }
        }
        .focusProperties {
            // A closing layer (still animating out) never takes focus back, by D-pad or by request.
            onEnter = { if (!isVisible) cancelFocusChange() }
            onExit = { if (isVisible && requestedFocusDirection != FocusDirection.Enter) cancelFocusChange() }
        }
        .focusRequester(entry)
        .focusGroup()

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = transition,
            enter = fadeIn(tween(scrimInMs, easing = Metro.Motion.Standard)),
            exit = fadeOut(tween(scrimOutMs, easing = Metro.Motion.Standard)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(scrim)
                    .pointerInput(Unit) { detectTapGestures { if (isVisible) dismiss() } },
            )
        }
        AnimatedVisibility(visibleState = transition, modifier = Modifier.align(alignment), enter = enter, exit = exit) {
            panel(layer)
        }
    }
}

/** The 1 px edge of a pure-black panel in OLED mode. */
internal val OledSeparator = Color(0x4DFFFFFF)

/** Per-layer bookkeeping that must not trigger recomposition. */
private class LayerSession {
    var isOpen = false
        private set
    private var backAtMs = Long.MIN_VALUE
    private var restoreFocus: FocusReturn.Ticket? = null

    fun open(restore: FocusReturn.Ticket?) {
        isOpen = true
        backAtMs = Long.MIN_VALUE
        restoreFocus = restore
    }

    fun backPressed() {
        backAtMs = SystemClock.uptimeMillis()
    }

    /**
     * Whether the close follows a Back press (which already played BACK). Timed rather than a flag, because Back does
     * not always close: on a menu sub-page it only steps back a page.
     */
    fun closedByBack(): Boolean =
        backAtMs != Long.MIN_VALUE && SystemClock.uptimeMillis() - backAtMs <= BACK_CLOSE_WINDOW_MS

    /** Returns the focus return captured on open. */
    fun close(): FocusReturn.Ticket? {
        isOpen = false
        return restoreFocus.also { restoreFocus = null }
    }
}

/** Back → recomposition with visible = false takes a frame or two. */
private const val BACK_CLOSE_WINDOW_MS = 200L

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun MetroFlyoutPreview() = PreviewHost {
    MetroFlyout(title = "Quick settings", visible = true, onDismiss = {}) {
        FlyoutSlider(MetroIcons.Sun, "Brightness", 0.6f) {}
        FlyoutSlider(MetroIcons.Volume, "Volume", 0.35f) {}
        FlyoutSection("Performance")
        FlyoutChoice("Profile", listOf(0 to "Standard", 1 to "Performance", 2 to "High"), selected = 1) {}
        FlyoutToggle("Sounds", checked = true) {}
        FlyoutItem(MetroIcons.Wifi, "Wi-Fi") {}
        FlyoutItem(MetroIcons.Settings, "All settings") {}
    }
}
