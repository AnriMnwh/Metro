package app.metro.launcher.ui.dashboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Pane
import app.metro.launcher.input.FocusMemory
import app.metro.launcher.input.focusMemory
import app.metro.launcher.ui.theme.Metro

/**
 * What the dashboard hands each pane: its own [memory] (one per pane, restored when the pane is entered), [onEvent]
 * for nav events, and internally the entrance clock and the focus report that keeps the focused item in view.
 */
@Stable
class PaneHost internal constructor(
    val memory: FocusMemory,
    val onEvent: (NavEvent) -> Unit,
    internal val entrance: Entrance,
    private val onItemFocused: (left: Float, right: Float) -> Unit,
) {
    internal fun reportFocus(left: Dp, right: Dp) = onItemFocused(left.value, right.value)
}

/**
 * A focusable item at pane-local ([x], [y]) of size [w] x [h]: placement, the entrance stagger of [column], focus
 * memory under [key], and a report of its horizontal extent on focus so the shell keeps it in view. Put it first in
 * the item's modifier, before the item's own `focusable`.
 */
fun Modifier.paneItem(host: PaneHost, key: Any, x: Dp, y: Dp, w: Dp, h: Dp, column: Int = 0): Modifier = this
    .offset(x, y)
    .entrance(host.entrance, column)
    .onFocusChanged { if (it.hasFocus) host.reportFocus(x, x + w) }
    .focusMemory(host.memory, key)
    .size(w, h)

/** A non-focusable element (section header, decoration) at pane-local ([x], [y]) with the entrance of [column]. */
fun Modifier.panePlace(host: PaneHost, x: Dp, y: Dp, column: Int = 0): Modifier = this
    .offset(x, y)
    .entrance(host.entrance, column)

/**
 * One pane of the strip. [width] is the pane's content extent (the shell adds the 60 px gap between panes); x=0 of
 * the content lands on the left margin when the pane is current. [entryKey] is the memory key focused when the pane is
 * entered with nothing remembered (for Home: the hero). [content] must apply the given modifier to its root.
 */
class PaneSpec(
    val pane: Pane,
    val title: String,
    val width: Dp,
    val entryKey: Any,
    val content: @Composable (host: PaneHost, modifier: Modifier) -> Unit,
)

/** Top-left chrome: profile picture (or monogram), score chip, and whether the notification square is shown. */
data class ChromeState(
    val profileName: String = "",
    val picture: ImageBitmap? = null,
    val score: Int? = null,
    val showNotifications: Boolean = true,
    val onProfile: () -> Unit = {},
)

// --- Entrance stagger --------------------------------------------------------------------------------------------

/** Clock for the first-show stagger: each column starts 33 ms after the previous one. */
@Stable
internal class Entrance(start: Float) {
    val elapsed = Animatable(start)
}

/** [startAtEnd]: the stagger has already been shown once (before a DEEP rebuild); start finished. */
@Composable
internal fun rememberEntrance(play: Boolean, startAtEnd: Boolean = false): Entrance {
    val inspection = LocalInspectionMode.current
    val entrance = remember { Entrance(if (inspection || startAtEnd) ENTRANCE_END_MS else 0f) }
    LaunchedEffect(play) {
        if (play) entrance.elapsed.animateTo(ENTRANCE_END_MS, tween(ENTRANCE_END_MS.toInt(), easing = LinearEasing))
    }
    return entrance
}

/** Fades and slides an element in from 60 px to the right, starting at its column's stagger offset. Draw-phase only. */
internal fun Modifier.entrance(entrance: Entrance, column: Int): Modifier = graphicsLayer {
    val start = column.coerceIn(0, ENTRANCE_MAX_COLUMN) * Metro.Motion.StaggerPerColumnMs
    val t = ((entrance.elapsed.value - start) / Metro.Motion.PaneSlideMs).coerceIn(0f, 1f)
    val p = Metro.Motion.Standard.transform(t)
    alpha = p
    translationX = (1f - p) * Metro.Motion.EntranceSlide.toPx()
}

private const val ENTRANCE_MAX_COLUMN = 12
private const val ENTRANCE_END_MS = (Metro.Motion.PaneSlideMs + Metro.Motion.StaggerPerColumnMs * ENTRANCE_MAX_COLUMN).toFloat()
