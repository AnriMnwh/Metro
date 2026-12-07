package app.metro.launcher.ui.guide

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.focusReturnPoint
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.components.MetroFlyout
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.drawFocusFrame
import app.metro.launcher.ui.components.rememberFocusFeedback
import app.metro.launcher.ui.theme.Metro
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

/**
 * The Guide: quick settings flyout. Refreshes the performance state when it opens. Rows that open another
 * overlay emit [NavEvent.Open]; once the overlay leaves the stack the host keeps this composed with [visible] false
 * for the slide-out, then removes it.
 */
@Composable
fun GuideFlyout(visible: Boolean = true, onEvent: (NavEvent) -> Unit) {
    val host = remember(onEvent) {
        GuideHost(GuideContext.LAUNCHER, leave = { then -> then() }, openOverlay = { onEvent(NavEvent.Open(it)) })
    }
    MetroFlyout(title = "Quick settings", visible = visible, onDismiss = { onEvent(NavEvent.CloseOverlay) }) {
        GuideContent(host)
    }
}

// ---- shared helpers for the guide package ----

/** Increments on every ON_RESUME; key `remember` blocks on it to re-check permissions after a trip to Settings. */
@Composable
internal fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Non-focusable explanatory text aligned with the flyout rows. */
@Composable
internal fun FlyoutNote(text: String) {
    BasicText(
        text = text,
        style = Metro.Type.ListSubLine,
        modifier = Modifier.padding(horizontal = Metro.Dimens.MenuInset, vertical = 16.dp),
    )
}

/**
 * Focusable cell with the 3 px focus frame inside its bounds. A / tap run [onConfirm]; other pad actions go to
 * [onAction] first. [description] and [selected] are for accessibility, for cells whose content is not text.
 */
@Composable
internal fun FocusCell(
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onAction: (PadAction) -> Boolean = { false },
    description: String? = null,
    selected: Boolean = false,
    onConfirm: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val sounds = LocalAppGraph.current.sounds
    val feedback = rememberFocusFeedback(sounds)
    val interaction = remember { MutableInteractionSource() }
    val confirm = { sounds.play(UiSound.SELECT); onConfirm() }
    Box(
        modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusReturnPoint()
            .onFocusChanged(feedback::onFocusChanged)
            .padInput { action ->
                if (action == PadAction.CONFIRM) {
                    confirm()
                    true
                } else {
                    onAction(action)
                }
            }
            .drawWithContent {
                drawContent()
                drawFocusFrame(feedback.ring.value, FrameStyle.Inside)
            }
            .clickable(interaction, indication = null, onClick = confirm)
            .semantics {
                description?.let { contentDescription = it }
                this.selected = selected
            },
        content = content,
    )
}

/**
 * Wraps a list whose focused row can disappear (dismiss, unhide). When [count] shrinks, focus is re-entered
 * into the group instead of being lost.
 */
@Composable
internal fun FocusRefuge(count: Int, content: @Composable ColumnScope.() -> Unit) {
    val requester = remember { FocusRequester() }
    var previous by remember { mutableIntStateOf(count) }
    LaunchedEffect(count) {
        if (count in 1 until previous) {
            withFrameNanos { }
            runCatching { requester.requestFocus(FocusDirection.Enter) }
        }
        previous = count
    }
    Column(Modifier.focusRequester(requester).focusGroup(), content = content)
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun GuideFlyoutPreview() = PreviewHost { GuideFlyout {} }
