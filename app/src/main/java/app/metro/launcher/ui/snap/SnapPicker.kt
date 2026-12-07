package app.metro.launcher.ui.snap

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.SnapController
import app.metro.launcher.core.runPackage
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.MetroFlyout
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PackageIcon
import app.metro.launcher.ui.guide.FlyoutNote
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Most candidate rows shown; within the package-icon cache, so scrolling back never reloads icons. */
private const val MAX_CANDIDATES = 24

/** The user-visible name of the picker and of the rows that open it. */
const val SIDE_BY_SIDE = "Open side by side"

/** What the launcher picker pairs with: still resolving, nothing known, or the app that was in front. */
private sealed interface MainApp {
    data object Loading : MainApp
    data object None : MainApp
    data class Found(val entry: AppEntry) : MainApp
}

/**
 * "Open side by side" from Quick settings: the candidates beside the app that was in front before Metro, under
 * "Beside <label>" (or "Open a game first" when there is none). The picker closes only once the split has started;
 * a failure stays here with its reason, and further picks are ignored while one is starting.
 */
@Composable
fun SnapPicker(visible: Boolean = true, onEvent: (NavEvent) -> Unit) {
    val graph = LocalAppGraph.current
    val self = LocalContext.current.packageName
    val scope = rememberCoroutineScope()
    val close = { onEvent(NavEvent.CloseOverlay) }
    var failure by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val main by produceState<MainApp>(MainApp.Loading, graph) {
        value = previousApp(graph, self)?.let { MainApp.Found(it) } ?: MainApp.None
    }
    MetroFlyout(title = SIDE_BY_SIDE, visible = visible, onDismiss = close) {
        when (val m = main) {
            MainApp.Loading -> SnapRows(header = null, candidates = null, failure = null, emptyNote = null, onBack = close) {}
            MainApp.None -> SnapRows(
                header = "Open a game first, then come back here.",
                candidates = emptyList(), failure = null, emptyNote = null, onBack = close,
            ) {}
            is MainApp.Found -> SnapCandidateRows(
                main = m.entry.label,
                excludingPackage = m.entry.runPackage,
                failure = failure,
                onBack = close,
            ) { side ->
                if (busy) return@SnapCandidateRows
                busy = true
                failure = null
                // The picker's scope lives as long as the picker: it closes only after snap() has answered.
                scope.launch {
                    failure = snapBeside(graph.snap, side, m.entry, close)
                    busy = false
                }
            }
        }
    }
}

/**
 * Starts [side] beside [main]; on success runs [close] and returns null, else returns the reason to show (and does not
 * close). Closing first would cancel the caller's scope before the split starts.
 */
internal suspend fun snapBeside(snap: SnapController, side: AppEntry, main: AppEntry, close: () -> Unit): String? {
    if (snap.snap(side.key, main.key)) {
        close()
        return null
    }
    return if (side.runPackage == main.runPackage) {
        "${side.label} is already open. Pick another app."
    } else {
        "Couldn't open ${side.label} beside ${main.label}. It may not support side by side; try another app."
    }
}

/**
 * The app in front before Metro (usage access), else the newest launch Metro recorded, as a launcher entry; null when
 * neither is known. A game running in the app in front wins, because the emulator's own label would hide the game.
 * The same choice [SnapController.candidates] leaves out.
 */
internal suspend fun previousApp(graph: AppGraph, selfPackage: String): AppEntry? {
    withTimeoutOrNull(1_500L) { graph.apps.settled.first { it } }
    val apps = graph.apps.apps.value
    val recents = graph.library.recents.first()
    val pkg = graph.usage.lastForegroundApp(excludingPackage = selfPackage)
    val running = pkg?.let { graph.roms.running(it)?.key }
    return app.metro.launcher.core.resolvePreviousAppEntry(apps, recents, pkg, running)
}

/**
 * The candidate rows shared by [SnapPicker], the app menu and the in-game Quick settings: "Beside [main]" on top
 * ([main] null shows no header), then [failure] if any, then the apps without [excludingPackage]. Reaches
 * `graph.snap` only when composed.
 */
@Composable
fun SnapCandidateRows(
    main: String?,
    excludingPackage: String?,
    failure: String?,
    onBack: () -> Unit,
    onPick: (AppEntry) -> Unit,
) {
    val snap = LocalAppGraph.current.snap
    val candidates by produceState<List<AppEntry>?>(null, snap, excludingPackage) {
        // Capped: every row is composed (the flyout column scrolls) and loads an icon; pins come first.
        value = snap.candidates(excludingPackage).take(MAX_CANDIDATES)
    }
    SnapRows(main?.let { "Beside $it" }, candidates, failure, "No app here can open side by side.", onBack, onPick)
}

/**
 * Header, failure and rows inside one focus group that focus enters through its own requester, so a row is always
 * focused: loading and empty states ([emptyNote]) have a Back row ([onBack]), which is also what keeps B working in the overlay
 * window, where an unfocused window gets no keys.
 */
@Composable
private fun SnapRows(
    header: String?,
    candidates: List<AppEntry>?,
    failure: String?,
    emptyNote: String?,
    onBack: () -> Unit,
    onPick: (AppEntry) -> Unit,
) {
    val group = remember { FocusRequester() }
    val phase = when {
        candidates == null -> 0
        candidates.isEmpty() -> 1
        else -> 2
    }
    LaunchedEffect(phase) {
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching { group.requestFocus(FocusDirection.Enter) }
    }
    Column(Modifier.fillMaxWidth().focusRequester(group).focusGroup()) {
        header?.let { FlyoutNote(it) }
        failure?.let { FlyoutNote(it) }
        when {
            candidates == null -> {
                FlyoutNote("Loading…")
                FlyoutItem(MetroIcons.Previous, "Back", onBack)
            }
            candidates.isEmpty() -> {
                emptyNote?.let { FlyoutNote(it) }
                FlyoutItem(MetroIcons.Previous, "Back", onBack)
            }
            else -> candidates.forEach { entry ->
                key(entry.key) { CandidateRow(entry) { onPick(entry) } }
            }
        }
    }
}

/** A flyout row with the app's own icon in the glyph slot. */
@Composable
private fun CandidateRow(entry: AppEntry, onClick: () -> Unit) =
    FlyoutItem(entry.label, leading = { modifier -> PackageIcon(entry.packageName, Metro.Dimens.MenuIcon, modifier) }, onClick = onClick)
