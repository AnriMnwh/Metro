package app.metro.phone.ui.motion

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.metro.core.ui.MetroEasings
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.ui.theme.LaunchTransitionStyle
import app.metro.phone.ui.theme.PhoneMotion
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Windows Phone Silverlight `TiltEffect.cs` (`PlaneProjection`) reproduced at locked 120 Hz without per-move
 * coroutine allocation: touching near a corner physically depresses that corner in 3D space, cancels cleanly if the
 * user starts scrolling past touch slop, and smoothly springs back when released or disabled.
 */
fun Modifier.metroTilt(
    enabled: Boolean = true,
    colSpan: Int = 2,
    rowSpan: Int = 2,
    hapticOnPress: Boolean = false,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val haptics = LocalPhoneGraph.current.haptics
    val rotX = remember { Animatable(0f) }
    val rotY = remember { Animatable(0f) }
    val pressScale = remember { Animatable(1f) }
    var directRx by remember { mutableFloatStateOf(0f) }
    var directRy by remember { mutableFloatStateOf(0f) }
    var directScale by remember { mutableFloatStateOf(1f) }
    var trackingDirect by remember { mutableStateOf(false) }

    val areaScale = remember(colSpan, rowSpan) {
        val units = (colSpan * rowSpan).coerceAtLeast(1)
        (1f / sqrt(units / 4f).coerceAtLeast(0.8f)).coerceIn(0.45f, 1.15f)
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            trackingDirect = false
            val releaseSpec = tween<Float>(PhoneMotion.TiltReleaseMs, easing = MetroEasings.TurnstileIn)
            launch { rotX.animateTo(0f, releaseSpec) }
            launch { rotY.animateTo(0f, releaseSpec) }
            launch { pressScale.animateTo(1f, releaseSpec) }
        }
    }

    this
        .pointerInput(enabled, colSpan, rowSpan, hapticOnPress) {
            if (!enabled) return@pointerInput
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)

                fun computeTargets(pos: Offset): Triple<Float, Float, Float> {
                    val nx = ((pos.x / w) * 2f - 1f).coerceIn(-1f, 1f)
                    val ny = ((pos.y / h) * 2f - 1f).coerceIn(-1f, 1f)
                    val maxDeg = PhoneMotion.TiltMaxDegrees * areaScale
                    val rx = -ny * maxDeg
                    val ry = nx * maxDeg
                    val centerFactor = 1f - (hypot(nx, ny) / 1.414f).coerceIn(0f, 1f) * 0.35f
                    val sc = 1f - (1f - PhoneMotion.TiltPressScale) * centerFactor
                    return Triple(rx, ry, sc)
                }

                val (rx0, ry0, sc0) = computeTargets(down.position)
                directRx = rx0
                directRy = ry0
                directScale = sc0
                trackingDirect = false
                if (hapticOnPress) haptics.tiltPress()
                val pressJob = scope.launch {
                    launch { rotX.animateTo(rx0, tween(55, easing = MetroEasings.Standard)) }
                    launch { rotY.animateTo(ry0, tween(55, easing = MetroEasings.Standard)) }
                    launch { pressScale.animateTo(sc0, tween(55, easing = MetroEasings.Standard)) }
                }

                var draggedOut = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val active = event.changes.firstOrNull { it.id == down.id }
                    if (active == null || !active.pressed) break
                    val p = active.position
                    // Stop tilting immediately if user is scrolling past slop or leaves tile bounds
                    if (hypot(p.x - down.position.x, p.y - down.position.y) > slop * 1.8f ||
                        p.x < -16f || p.y < -16f || p.x > w + 16f || p.y > h + 16f
                    ) {
                        draggedOut = true
                        break
                    }
                    val (rx, ry, sc) = computeTargets(p)
                    directRx = rx
                    directRy = ry
                    directScale = sc
                    if (!pressJob.isActive) trackingDirect = true
                }

                pressJob.cancel()
                val startRx = if (trackingDirect) directRx else rotX.value
                val startRy = if (trackingDirect) directRy else rotY.value
                val startSc = if (trackingDirect) directScale else pressScale.value
                trackingDirect = false
                val releaseSpec = tween<Float>(if (draggedOut) 120 else PhoneMotion.TiltReleaseMs, easing = MetroEasings.TurnstileIn)
                scope.launch {
                    rotX.snapTo(startRx)
                    rotY.snapTo(startRy)
                    pressScale.snapTo(startSc)
                    launch { rotX.animateTo(0f, releaseSpec) }
                    launch { rotY.animateTo(0f, releaseSpec) }
                    launch { pressScale.animateTo(1f, releaseSpec) }
                }
            }
        }
        .graphicsLayer {
            rotationX = if (trackingDirect) directRx else rotX.value
            rotationY = if (trackingDirect) directRy else rotY.value
            val sc = if (trackingDirect) directScale else pressScale.value
            scaleX = sc
            scaleY = sc
            cameraDistance = 14f * density
        }
}

/**
 * Coordinates the **Windows Phone 8.1 `TurnstileFeatherTransition`** (or W10M Continuum Zoom) for **external app
 * launches** PLUS frame-by-frame **Android 16/17 Predictive Back 3D Scrubbing**!
 */
@Stable
class TurnstileState {
    enum class Phase { IDLE, EXITING_TO_APP, ENTERING_FROM_APP, PREDICTIVE_BACK }

    var phase by mutableStateOf(Phase.IDLE)
        private set

    var launchedId by mutableStateOf<String?>(null)
        private set

    var anchorRow by mutableIntStateOf(0)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    private var pendingAction: (() -> Unit)? = null
    private var launchedAtElapsedMs: Long = 0L
    private var pausedAfterLaunch: Boolean = false

    val isBusy: Boolean get() = phase == Phase.EXITING_TO_APP

    fun triggerLaunch(itemId: String, visibleTopRow: Int, onFireIntent: () -> Unit) {
        if (phase == Phase.EXITING_TO_APP) return
        launchedId = itemId
        anchorRow = visibleTopRow
        pendingAction = onFireIntent
        launchedAtElapsedMs = SystemClock.elapsedRealtime()
        pausedAfterLaunch = false
        progress = 0f
        phase = Phase.EXITING_TO_APP
    }

    fun scrubPredictiveBack(fraction: Float) {
        phase = Phase.PREDICTIVE_BACK
        progress = fraction.coerceIn(0f, 1f)
    }

    fun finishOrCancelPredictiveBack() {
        if (phase == Phase.PREDICTIVE_BACK) {
            phase = Phase.IDLE
            progress = 0f
        }
    }

    internal fun onLauncherPaused() {
        if (phase == Phase.EXITING_TO_APP || launchedId != null) {
            pausedAfterLaunch = true
        }
    }

    internal suspend fun runPhaseAnimation(style: LaunchTransitionStyle, isStillResumed: () -> Boolean) {
        when (phase) {
            Phase.IDLE, Phase.PREDICTIVE_BACK -> Unit
            Phase.EXITING_TO_APP -> {
                val anim = Animatable(0f)
                val totalMs = if (style == LaunchTransitionStyle.WP81_TURNSTILE_FEATHER) {
                    PhoneMotion.TurnstileOutMs + 140
                } else {
                    PhoneMotion.ContinuumZoomMs
                }
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = totalMs,
                        easing = if (style == LaunchTransitionStyle.WP81_TURNSTILE_FEATHER) {
                            MetroEasings.TurnstileOut
                        } else {
                            MetroEasings.Standard
                        },
                    ),
                ) {
                    progress = value
                }
                val fire = pendingAction
                pendingAction = null
                fire?.invoke()
                // Fallback ONLY if the external Activity failed to start (launcher stayed RESUMED the whole time)
                delay(750L)
                if (phase == Phase.EXITING_TO_APP && !pausedAfterLaunch && isStillResumed()) {
                    beginReturnEntrance()
                }
            }
            Phase.ENTERING_FROM_APP -> {
                val anim = Animatable(0f)
                val totalMs = if (style == LaunchTransitionStyle.WP81_TURNSTILE_FEATHER) {
                    PhoneMotion.TurnstileInMs + 120
                } else {
                    PhoneMotion.ContinuumZoomMs
                }
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = totalMs,
                        easing = if (style == LaunchTransitionStyle.WP81_TURNSTILE_FEATHER) {
                            MetroEasings.TurnstileIn
                        } else {
                            MetroEasings.MetroDecelerate
                        },
                    ),
                ) {
                    progress = value
                }
                phase = Phase.IDLE
                launchedId = null
                pausedAfterLaunch = false
                progress = 0f
            }
        }
    }

    fun onLauncherResumed() {
        if (phase == Phase.EXITING_TO_APP || (pausedAfterLaunch && launchedId != null)) {
            beginReturnEntrance()
        }
    }

    private fun beginReturnEntrance() {
        progress = 0f
        phase = Phase.ENTERING_FROM_APP
    }
}

val LocalTurnstile = staticCompositionLocalOf { TurnstileState() }

@Composable
fun TurnstileHostEffect(state: TurnstileState, style: LaunchTransitionStyle) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        state.onLauncherPaused()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        state.onLauncherResumed()
    }
    LaunchedEffect(state.phase, style) {
        state.runPhaseAnimation(style) { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
    }
}

/**
 * Applies `TurnstileFeather` 3D rotation around the **left bezel (`x = 0`) of the window** (or W10M Continuum Zoom).
 */
fun Modifier.turnstileFeatherItem(
    itemId: String,
    gridRow: Int,
    gridCol: Int,
    style: LaunchTransitionStyle,
): Modifier = composed {
    val turnstile = LocalTurnstile.current
    var leftInWindowPx by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }

    this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                val x = coords.positionInWindow().x
                val w = coords.size.width.toFloat().coerceAtLeast(1f)
                if (x != leftInWindowPx) leftInWindowPx = x
                if (w != widthPx) widthPx = w
            }
        }
        .graphicsLayer {
            val phase = turnstile.phase
            if (phase == TurnstileState.Phase.IDLE || phase == TurnstileState.Phase.PREDICTIVE_BACK) return@graphicsLayer

            val relRow = (gridRow - turnstile.anchorRow).coerceIn(0, 10)
            val isTapped = itemId == turnstile.launchedId
            val staggerFrac = (relRow * 0.045f + gridCol * 0.02f + if (isTapped && phase == TurnstileState.Phase.EXITING_TO_APP) 0.16f else 0f)
                .coerceAtMost(0.42f)
            val localT = ((turnstile.progress - staggerFrac) / (1f - staggerFrac)).coerceIn(0f, 1f)

            if (style == LaunchTransitionStyle.W10M_CONTINUUM_ZOOM) {
                if (phase == TurnstileState.Phase.EXITING_TO_APP) {
                    val s = if (isTapped) 1f + 0.14f * localT else 1f - 0.09f * localT
                    scaleX = s
                    scaleY = s
                    alpha = 1f - localT
                } else {
                    val s = 0.91f + 0.09f * localT
                    scaleX = s
                    scaleY = s
                    alpha = localT
                }
                return@graphicsLayer
            }

            val hingeOriginX = (-leftInWindowPx / widthPx).coerceIn(-12f, 0.5f)
            transformOrigin = TransformOrigin(hingeOriginX, 0.5f)
            cameraDistance = 18f * density

            if (phase == TurnstileState.Phase.EXITING_TO_APP) {
                rotationY = PhoneMotion.TurnstileOutDeg * localT
                alpha = (1f - localT * 1.18f).coerceIn(0f, 1f)
            } else {
                rotationY = PhoneMotion.TurnstileInFromDeg * (1f - localT)
                alpha = (localT * 1.35f).coerceIn(0f, 1f)
            }
        }
}

/**
 * Applies physical Predictive Back 3D Turnstile hinge rotation (`0° -> 74°` around `x = 0`) reading [fractionProvider]
 * exclusively inside `graphicsLayer` so scrubbing at 120 Hz causes ZERO root recompositions!
 */
fun Modifier.predictiveBackTurnstile(fractionProvider: () -> Float): Modifier = graphicsLayer {
    val fraction = fractionProvider()
    if (fraction <= 0.001f) return@graphicsLayer
    transformOrigin = TransformOrigin(0f, 0.5f)
    cameraDistance = 18f * density
    rotationY = PhoneMotion.TurnstileOutDeg * fraction
    alpha = (1f - fraction * 0.85f).coerceIn(0.15f, 1f)
}
