package app.metro.launcher.ui.online

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.LanSetup
import app.metro.launcher.core.LanState
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.QrMatrix
import app.metro.launcher.lan.QrEncoder
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.components.MetroLayer
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.whileAtLeast
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.ui.theme.marginEnd
import app.metro.launcher.ui.theme.marginStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Largest QR side in design px, quiet zone included; each module is a whole number of px so the code stays crisp. */
private const val QR_MAX_PX = 760
private const val QUIET_ZONE = 4

/** Width of the steps column, so long lines wrap well clear of the code. */
private val StepsWidth = 820.dp

/**
 * "Set up from phone", full screen: numbered steps and the address on the left, a large QR code on the right.
 * B closes it, back to whatever opened it. The server runs only while this screen is [onTop] and the activity is
 * RESUMED, so B, Home, the screen going off or the Guide opening over it stops it; the screen itself stays open
 * under a covering overlay. After a save it stays stopped until "New link" (or the next visit).
 */
@Composable
internal fun LanSetupScreen(visible: Boolean, onTop: Boolean, onEvent: (NavEvent) -> Unit) {
    MetroLayer(
        visible = visible,
        onDismiss = { onEvent(NavEvent.CloseOverlay) },
        scrim = Metro.Colors.Background,
        scrimInMs = Metro.Motion.ScreenFadeMs,
        scrimOutMs = Metro.Motion.ScreenFadeMs,
        enter = fadeIn(tween(Metro.Motion.ScreenFadeMs, easing = Metro.Motion.Standard)),
        exit = fadeOut(tween(Metro.Motion.ScreenFadeMs, easing = Metro.Motion.Standard)),
        alignment = Alignment.TopStart,
    ) { layer ->
        Box(Modifier.fillMaxSize().background(Metro.Colors.Background).then(layer)) {
            LanSetupContent(LocalAppGraph.current.lan, serving = visible && onTop)
        }
    }
}

@Composable
private fun LanSetupContent(lan: LanSetup, serving: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var generation by remember { mutableIntStateOf(0) }
    LaunchedEffect(lan, generation, serving) {
        if (!serving) return@LaunchedEffect
        var first = true
        lifecycle.whileAtLeast(Lifecycle.State.RESUMED) {
            if (first || lan.state.value !is LanState.Saved) {
                first = false
                lan.serve()
            }
        }
    }
    val state by lan.state.collectAsStateWithLifecycle()
    val s = state

    val safe = LocalSafeInsets.current
    val leftMargin = safe.marginStart(Metro.Dimens.LeftMargin)
    val rightMargin = safe.marginEnd(Metro.Dimens.LeftMargin)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = (maxWidth - leftMargin - rightMargin).coerceAtLeast(320.dp)
        val stepsW = minOf(StepsWidth, available * 0.56f)
        val qrMaxPx = minOf(QR_MAX_PX, (available - stepsW - 48.dp).value.toInt().coerceAtLeast(240))
        Row(Modifier.fillMaxSize().padding(start = leftMargin, end = rightMargin, top = Metro.Dimens.PivotTop)) {
            Column(Modifier.width(stepsW)) {
            BasicText("Set up from phone", style = Metro.Type.Title)
            Spacer(Modifier.height(48.dp))
            if (s is LanState.Serving) {
                Step(1, "Connect your phone to the same Wi-Fi as this device.")
                Step(2, "Point your phone's camera at the code, and open the link.")
                Step(3, "Paste your SteamGridDB key or add feeds, then tap Save.")
                Spacer(Modifier.height(24.dp))
                BasicText("No camera? Type this address:", style = Metro.Type.ListSubLine)
                // Host and token on their own lines, so the token never wraps mid-way.
                val (host, token) = splitUrl(s.url)
                UrlLine(host)
                UrlLine(token)
                Spacer(Modifier.height(16.dp))
                Countdown(s.expiresAtMs)
            } else if (serving && s is LanState.Idle) {
                // serve() is about to run (Wi-Fi lookup, bind, QR): the Idle it starts from is not "closed".
                BasicText("Starting…", style = Metro.Type.MenuTitle)
            } else {
                BasicText(message(s), style = Metro.Type.MenuTitle)
            }
            val actionsShown = !(serving && s is LanState.Idle)
            // The row is the screen's only focusable control and appears a frame or two after entry, when a cold
            // start has to re-serve; without this the layer's own entry request finds nothing and the settings
            // flyout below keeps the focus it trapped.
            val actionFocus = remember { FocusRequester() }
            val inputModes = LocalInputModeManager.current
            LaunchedEffect(actionsShown) {
                if (actionsShown) {
                    withFrameNanos { }
                    inputModes.requestInputMode(InputMode.Keyboard)
                    runCatching { actionFocus.requestFocus(FocusDirection.Enter) }
                }
            }
            if (actionsShown) {
                Spacer(Modifier.height(24.dp))
                Box(Modifier.offset(x = -Metro.Dimens.MenuInset).width(Metro.Dimens.MenuWidth).focusRequester(actionFocus)) {
                    FlyoutItem(MetroIcons.Refresh, if (s is LanState.Serving) "New link" else "Start again") { generation++ }
                }
            }
            Spacer(Modifier.height(24.dp))
            BasicText(
                "Plain HTTP: someone on this Wi-Fi could read what you send. Use a network you trust.",
                style = Metro.Type.ListSubLine.copy(color = Metro.Colors.TextTertiary),
            )
        }
        if (s is LanState.Serving) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                QrCode(s.qr, maxPx = qrMaxPx)
            }
        }
    }
    }
}

private fun message(s: LanState): String = when (s) {
    is LanState.Saved -> when {
        s.keySaved && s.sourcesSaved -> "Done — saved your key and feeds. Press B to go back."
        s.keySaved -> "Done — saved your key. Press B to go back."
        s.sourcesSaved -> "Done — saved your feeds. Press B to go back."
        else -> "Done — nothing changed. Press B to go back."
    }
    LanState.NoWifi -> "Connect to Wi-Fi first: the page is only reachable on your Wi-Fi network."
    LanState.Failed ->
        "The page could not start: Metro couldn't open a connection on this Wi-Fi network. " +
            "Reconnect to Wi-Fi, then start again."
    else -> "The page is closed."
}

/** One numbered step: the number in a contrasting accent badge, the text beside it. */
@Composable
private fun Step(number: Int, text: String) {
    val accent = LocalAccent.current
    Row(Modifier.padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Box(
            Modifier.size(32.dp).background(accent),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                number.toString(),
                style = Metro.Type.MenuLabel.copy(color = app.metro.launcher.ui.components.contentOnAccent(accent)),
            )
        }
        BasicText(text, style = Metro.Type.MenuTitle)
    }
}

/** "http://host:port/" and "token/" of a set-up [url]; the whole url as the host when it has no token part. */
private fun splitUrl(url: String): Pair<String, String> {
    val hostEnd = url.indexOf('/', url.indexOf("//") + 2)
    return if (hostEnd < 0) url to "" else url.substring(0, hostEnd + 1) to url.substring(hostEnd + 1)
}

@Composable
private fun UrlLine(text: String) {
    BasicText(text = text, style = Metro.Type.MenuTitle, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 8.dp))
}

/** Black modules on white with the quiet zone, as large as [QR_MAX_PX] allows in whole px. Draws without allocating. */
@Composable
private fun QrCode(qr: QrMatrix, maxPx: Int = QR_MAX_PX, modifier: Modifier = Modifier) {
    val modules = qr.size + 2 * QUIET_ZONE
    val modulePx = (maxPx / modules).coerceAtLeast(1)
    Canvas(modifier.size((modules * modulePx).dp)) {
        drawRect(Color.White)
        val m = modulePx.dp.toPx()
        val cell = Size(m, m)
        val n = qr.size
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (qr.dark[r * n + c]) drawRect(Color.Black, Offset((c + QUIET_ZONE) * m, (r + QUIET_ZONE) * m), cell)
            }
        }
    }
}

@Composable
private fun Countdown(expiresAtMs: Long) {
    val left by produceState(remaining(expiresAtMs), expiresAtMs) {
        while (value > 0) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            value = remaining(expiresAtMs)
        }
    }
    BasicText(text = "Closes in %d:%02d".format(left / 60, left % 60), style = Metro.Type.ListSubLine)
}

private fun remaining(expiresAtMs: Long): Long = ((expiresAtMs - System.currentTimeMillis() + 999) / 1_000L).coerceAtLeast(0L)

private class PreviewLan(url: String) : LanSetup {
    override val state: StateFlow<LanState> =
        MutableStateFlow(LanState.Serving(url, QrEncoder.encode(url)!!, System.currentTimeMillis() + 272_000L))
    override suspend fun serve() {}
}

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun LanSetupScreenPreview() = PreviewHost {
    val lan = remember { PreviewLan("http://192.168.1.20:41234/q3Zk8yTnRbW1xP0aLcVd2g/") }
    Box(Modifier.fillMaxSize().background(Metro.Colors.Background)) { LanSetupContent(lan, serving = true) }
}
