package app.metro.launcher.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.metro.launcher.core.BURN_IN_DIM_ALPHA
import app.metro.launcher.core.BURN_IN_IDLE_MS
import app.metro.launcher.core.BURN_IN_SHIFT_PERIOD_MS
import app.metro.launcher.core.Shift
import app.metro.launcher.core.burnInShift
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Anti-burn-in state: a slow ±3 design-px orbit ([shift]) and a dim after [BURN_IN_IDLE_MS] without [poke].
 * Both are driven by timers that exist only while the lifecycle is at least STARTED (see [rememberBurnInState]).
 */
@Stable
class BurnInState internal constructor(private val now: () -> Long = SystemClock::uptimeMillis) {
    private val step = mutableIntStateOf(0)
    private val _dimmed = mutableStateOf(false)
    private var lastInteractionMs = now()

    /** Current offset; read it in a draw/layer lambda so a step invalidates the layer only. */
    val shift: State<Shift> = derivedStateOf { burnInShift(step.intValue) }

    val dimmed: Boolean get() = _dimmed.value

    /** A user event. Returns true if the screen was dimmed: the caller consumes the event, it only wakes the screen. */
    fun poke(): Boolean {
        lastInteractionMs = now()
        if (!_dimmed.value) return false
        _dimmed.value = false
        return true
    }

    internal fun advance() {
        step.intValue++
    }

    /** Idle time left before dimming; <= 0 means dim now. */
    internal fun idleRemainingMs(): Long = BURN_IN_IDLE_MS - (now() - lastInteractionMs)

    internal fun dim() {
        _dimmed.value = true
    }

    /** A fresh start (back from another app) counts as interaction and clears the dim. */
    internal fun reset() {
        lastInteractionMs = now()
        _dimmed.value = false
    }

    internal suspend fun runTimers() = coroutineScope {
        launch {
            while (true) {
                delay(BURN_IN_SHIFT_PERIOD_MS)
                advance()
            }
        }
        launch {
            while (true) {
                val left = idleRemainingMs()
                if (left > 0) {
                    delay(left)
                } else {
                    dim()
                    snapshotFlow { _dimmed.value }.first { !it }
                }
            }
        }
    }
}

/** Null = the feature is off: [burnInShift] does nothing and no scrim is drawn. */
val LocalBurnIn = staticCompositionLocalOf<BurnInState?> { null }

/** Remembers the state; its timers run only while [enabled] and the lifecycle is at least STARTED. */
@Composable
fun rememberBurnInState(enabled: Boolean): BurnInState {
    val state = remember { BurnInState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(enabled, lifecycle) {
        if (!enabled) {
            state.reset()
            return@LaunchedEffect
        }
        // Timers run while STARTED and are cancelled on stop; each start counts as an interaction.
        lifecycle.whileAtLeast(Lifecycle.State.STARTED) {
            state.reset()
            state.runTimers()
        }
    }
    return state
}

/** Translates by the current burn-in shift in the layer (no recomposition or relayout). No-op without [LocalBurnIn]. */
@Composable
fun Modifier.burnInShift(): Modifier {
    val state = LocalBurnIn.current ?: return this
    val shift = state.shift
    return this.graphicsLayer {
        val s = shift.value
        translationX = s.x * density
        translationY = s.y * density
    }
}

/** Black scrim that fades to [BURN_IN_DIM_ALPHA] while dimmed. Draw-only: it never takes input. */
@Composable
fun BurnInDimLayer() {
    val state = LocalBurnIn.current ?: return
    val alpha by animateFloatAsState(
        targetValue = if (state.dimmed) BURN_IN_DIM_ALPHA else 0f,
        animationSpec = tween(durationMillis = if (state.dimmed) DIM_FADE_MS else WAKE_FADE_MS, easing = LinearEasing),
        label = "burnInDim",
    )
    Box(Modifier.fillMaxSize().drawBehind { if (alpha > 0f) drawRect(Color.Black, alpha = alpha) })
}

private const val DIM_FADE_MS = 1000
private const val WAKE_FADE_MS = 150
