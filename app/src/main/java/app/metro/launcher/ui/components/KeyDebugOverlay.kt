package app.metro.launcher.ui.components

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import app.metro.launcher.ui.theme.Metro

/**
 * Wraps [content] and, while [enabled] (Launcher settings > Internal > Key overlay), prints the last three key events
 * (key code name, number, action, scan code, input device) at the top centre, for on-device button mapping checks.
 * Observes only; never consumes. [content] keeps its place in the tree either way, so toggling never rebuilds it.
 */
@Composable
fun KeyDebugOverlay(enabled: Boolean, content: @Composable () -> Unit) {
    val on by rememberUpdatedState(enabled)
    var lines by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(enabled) { if (!enabled) lines = emptyList() }
    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                if (on) lines = (listOf(describe(e.nativeKeyEvent)) + lines).take(3)
                false
            },
    ) {
        content()
        if (enabled && lines.isNotEmpty()) {
            BasicText(
                text = lines.joinToString("\n"),
                style = Metro.Type.TileLabel.copy(fontSize = Metro.Type.SectionHeader.fontSize),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .background(Color(0xCC000000))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

private fun describe(e: NativeKeyEvent): String {
    val action = when (e.action) {
        NativeKeyEvent.ACTION_DOWN -> if (e.repeatCount > 0) "REPEAT" else "DOWN"
        NativeKeyEvent.ACTION_UP -> "UP"
        else -> e.action.toString()
    }
    return "${NativeKeyEvent.keyCodeToString(e.keyCode)} (${e.keyCode}) $action · scan ${e.scanCode} · ${e.device?.name ?: "device ${e.deviceId}"}"
}
