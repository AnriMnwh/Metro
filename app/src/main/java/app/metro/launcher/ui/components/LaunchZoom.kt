package app.metro.launcher.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.metro.launcher.core.AppKey
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.delay

/** Drives the "tile zooms to full screen, then the app starts" transition. One launch at a time. */
@Stable
class LaunchZoomState {
    internal class Request(val key: AppKey, val from: Rect, val color: Color)

    internal var request by mutableStateOf<Request?>(null)
        private set

    /** True from [launch] until the launcher resumes again (or the launch evidently failed). */
    val isLaunching: Boolean get() = request != null

    /** [from] is in root coordinates. Ignored while a launch is in progress. */
    fun launch(key: AppKey, from: Rect, color: Color) {
        if (request == null) request = Request(key, from, color)
    }

    internal fun reset() {
        request = null
    }
}

val LocalLaunchZoom = staticCompositionLocalOf<LaunchZoomState> { error("no LaunchZoomState") }

/**
 * Draws the zooming rectangle above everything else (place it last in the root Box) and calls [onLaunch] when the
 * zoom completes. The full-screen fill stays until the next ON_RESUME, so returning to the launcher reveals it
 * unchanged; if the launcher is still resumed [FAILED_LAUNCH_MS] after [onLaunch] the launch failed and it resets.
 */
@Composable
fun LaunchZoomHost(state: LaunchZoomState, onLaunch: (AppKey) -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state.reset() }
    val request = state.request ?: return
    val launch by rememberUpdatedState(onLaunch)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val progress = remember(request) { Animatable(0f) }
    LaunchedEffect(request) {
        progress.animateTo(1f, tween(Metro.Motion.LaunchZoomMs, easing = Metro.Motion.Standard))
        launch(request.key)
        delay(FAILED_LAUNCH_MS)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) state.reset()
    }
    Canvas(
        Modifier
            .fillMaxSize()
            // Swallow touches while the zoom covers the screen.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
    ) {
        val to = Rect(Offset.Zero, size)
        val from = if (request.from.isEmpty) to.deflate(size.minDimension / 3) else request.from
        val r = lerp(from, to, progress.value)
        drawRect(request.color, topLeft = r.topLeft, size = r.size)
    }
}

private const val FAILED_LAUNCH_MS = 1500L
