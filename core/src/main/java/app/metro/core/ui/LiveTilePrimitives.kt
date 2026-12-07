package app.metro.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

/**
 * Staggered, lifecycle-aware Live Tile ticker shared between Phone Start and Handheld Dashboard.
 * Automatically pauses whenever the activity is backgrounded (`< RESUMED`) or disabled (e.g., burn-in dim / gaming).
 */
@Composable
fun rememberCoreTileTick(seedKey: String, enabled: Boolean, basePeriodMs: Long = 6_200L): Int {
    var tick by remember(seedKey) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(seedKey, enabled, basePeriodMs, lifecycle) {
        if (!enabled || basePeriodMs <= 0L) return@LaunchedEffect
        val hash = seedKey.hashCode() and 0x7FFFFFFF
        val initialDelay = 1_600L + (hash % 3_800)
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

/** 3D X-axis flip transition between front and back Live Tile faces. */
@Composable
fun CoreFlipTileFaces(
    showBack: Boolean,
    halfDurationMs: Int = 270,
    front: @Composable BoxScope.() -> Unit,
    back: @Composable BoxScope.() -> Unit,
) {
    val angle = remember { Animatable(0f) }
    var renderedBack by remember { mutableStateOf(showBack) }

    LaunchedEffect(showBack) {
        if (showBack == renderedBack) {
            if (angle.value != 0f) {
                angle.animateTo(0f, tween(halfDurationMs, easing = MetroEasings.TurnstileIn))
            }
            return@LaunchedEffect
        }
        angle.animateTo(90f, tween(halfDurationMs, easing = MetroEasings.TurnstileOut))
        renderedBack = showBack
        angle.snapTo(-90f)
        angle.animateTo(0f, tween(halfDurationMs, easing = MetroEasings.TurnstileIn))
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

/** Vertical slide peek Live Tile transition (used by Photos / Captures & Weather Live Tiles). */
@Composable
fun CorePeekSlideFaces(
    showBack: Boolean,
    durationMs: Int = 580,
    front: @Composable BoxScope.() -> Unit,
    back: @Composable BoxScope.() -> Unit,
) {
    val fraction by animateFloatAsState(
        targetValue = if (showBack) 1f else 0f,
        animationSpec = tween(durationMs, easing = MetroEasings.TurnstileIn),
        label = "corePeekSlide",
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
