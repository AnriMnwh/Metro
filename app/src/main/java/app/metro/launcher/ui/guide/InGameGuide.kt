package app.metro.launcher.ui.guide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.Feature
import app.metro.launcher.core.ForegroundSession
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.isOn
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.system.snap.isSnapSupported
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.MetroFlyout
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.snap.SIDE_BY_SIDE
import app.metro.launcher.ui.snap.SnapCandidateRows
import kotlinx.coroutines.delay

/**
 * Callbacks from the in-game Guide to the accessibility overlay. [leave] removes the overlay and then runs its
 * argument; [close] only removes the overlay. [snap] removes the overlay and opens the chosen app side by side with
 * the game; its row shows only while it is non-null and Feature SNAP is on.
 */
class InGameActions(
    val home: () -> Unit,
    val closeGame: (ForegroundSession) -> Unit,
    val screenshot: () -> Unit,
    val close: () -> Unit,
    val leave: (() -> Unit) -> Unit,
    val snap: ((AppKey) -> Unit)? = null,
    val openSwitcher: (() -> Unit)? = null,
)

/**
 * Quick settings over a running game: the in-game extras (Home, Switch app, Close game, Screenshot, playtime) above the
 * shared [GuideContent]. Lives in the overlay window, so it never captures or restores launcher focus. B or the scrim →
 * [InGameActions.close] (on the Close game confirmation page, back to the main page instead).
 */
@Composable
fun InGameGuide(session: ForegroundSession?, usageAccess: Boolean, canClose: Boolean, actions: InGameActions) {
    val graph = LocalAppGraph.current
    val label = session?.label?.takeIf { it.isNotBlank() }
    var confirming by remember { mutableStateOf(false) }
    var snapping by remember { mutableStateOf(false) }
    val prefs by graph.settings.prefs.collectAsStateWithLifecycle(null)
    // Not graph.snap here: its first access builds the app repository. The controller is reached from the page.
    val snap = actions.snap?.takeIf { prefs?.isOn(Feature.SNAP) == true && isSnapSupported(LocalContext.current) }
    val focus = LocalFocusManager.current
    val host = remember(actions) { GuideHost(GuideContext.IN_GAME, actions.leave, null) }

    // The row that held focus leaves composition when the page swaps; put focus back inside the panel.
    // On the confirmation page it lands on Cancel, so a stray A press never closes the game. The side-by-side rows
    // place focus themselves.
    LaunchedEffect(confirming, snapping) {
        if (snapping) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching {
            focus.moveFocus(FocusDirection.Enter)
            if (confirming) focus.moveFocus(FocusDirection.Down)
        }
    }

    MetroFlyout(
        title = when {
            confirming -> "Close game"
            snapping -> SIDE_BY_SIDE
            else -> label ?: "Quick settings"
        },
        visible = true,
        onDismiss = {
            when {
                confirming -> confirming = false
                snapping -> snapping = false
                else -> actions.close()
            }
        },
        returnFocus = false,
    ) {
        if (snapping && snap != null) {
            SnapCandidateRows(
                main = label,
                excludingPackage = session?.packageName,
                failure = null,
                onBack = { snapping = false },
            ) { snap(it.key) }
        } else if (confirming && session != null) {
            FlyoutNote("Close ${label ?: session.packageName}? Unsaved progress is lost.")
            FlyoutItem(MetroIcons.Trash, "Close") { confirming = false; actions.closeGame(session) }
            FlyoutItem(MetroIcons.Previous, "Cancel") { confirming = false }
        } else {
            if (session != null && usageAccess) {
                val now by produceState(System.currentTimeMillis(), session.sinceMs) {
                    while (true) {
                        val elapsed = (System.currentTimeMillis() - session.sinceMs).coerceAtLeast(0L)
                        delay(MINUTE_MS - elapsed % MINUTE_MS)
                        value = System.currentTimeMillis()
                    }
                }
                FlyoutNote(playtimeText(now - session.sinceMs))
            }
            actions.openSwitcher?.let { open ->
                FlyoutItem(MetroIcons.Switcher, "Switch app") { open() }
            }
            FlyoutItem(MetroIcons.Home, "Home") { actions.home() }
            if (session != null && usageAccess && canClose) {
                FlyoutItem(MetroIcons.Trash, "Close game") { confirming = true }
            }
            FlyoutItem(MetroIcons.Image, "Screenshot") { actions.screenshot() }
            snap?.let { FlyoutItem(MetroIcons.Snap, SIDE_BY_SIDE) { snapping = true } }
            if (!usageAccess) {
                FlyoutItem(MetroIcons.Info, "Allow usage access") { actions.leave { graph.usage.openAccessSettings() } }
                FlyoutNote("Shows how long you have played and lets you close the game.")
            }
            GuideContent(host)
        }
    }
}

private const val MINUTE_MS = 60_000L

/** "Playing for 1 h 12 min"; whole minutes, rounded down. */
internal fun playtimeText(elapsedMs: Long): String {
    val minutes = (elapsedMs.coerceAtLeast(0L) / MINUTE_MS).toInt()
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "Playing for $m min"
        m == 0 -> "Playing for $h h"
        else -> "Playing for $h h $m min"
    }
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun InGameGuidePreview() = PreviewHost {
    InGameGuide(
        session = ForegroundSession("com.example.game", "Hades", System.currentTimeMillis() - 72 * MINUTE_MS),
        usageAccess = true,
        canClose = true,
        actions = InGameActions({}, {}, {}, {}, { it() }),
    )
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun InGameGuideNoUsagePreview() = PreviewHost {
    InGameGuide(
        session = null,
        usageAccess = false,
        canClose = false,
        actions = InGameActions({}, {}, {}, {}, { it() }),
    )
}
