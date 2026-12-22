package app.metro.launcher.core

/** Dashboard panes in strip order. Which of them are shown is [NavState.panes]. */
enum class Pane { PINS, HOME, ACTIVITY, WHATS_ON, STORE }

enum class Screen { DASHBOARD, COLLECTION }

sealed interface Overlay {
    data class AppMenu(val key: AppKey) : Overlay
    data object Guide : Overlay
    data object LauncherSettings : Overlay
    /** Launcher settings opened directly on its "Online content" page. */
    data object OnlineSettings : Overlay
    /** Full-screen "Set up from phone" (QR code and steps), above whatever opened it. */
    data object LanSetup : Overlay
    data object NotificationCenter : Overlay
    data object BackgroundBrowser : Overlay
    data object Setup : Overlay
    data object SnapPicker : Overlay
    data object AppSwitcher : Overlay
}

/** One-shot side effect for the root to perform, then acknowledge with [NavEvent.EffectConsumed]. */
sealed interface NavEffect {
    data object LaunchPreviousApp : NavEffect
}

data class NavState(
    val screen: Screen = Screen.DASHBOARD,
    val pane: Pane = Pane.HOME,
    /** Last element is the top-most overlay. */
    val overlays: List<Overlay> = emptyList(),
    /** Incremented whenever the Home hero must take focus. */
    val homeFocusEpoch: Int = 0,
    val lastHomePressMs: Long = -1L,
    val effect: NavEffect? = null,
    /** Panes currently on the strip, in strip order. HOME is always kept. */
    val panes: List<Pane> = Pane.entries,
)

sealed interface NavEvent {
    data object Back : NavEvent
    data class HomePressed(val wasVisible: Boolean, val atMs: Long) : NavEvent
    data class ShiftPane(val delta: Int) : NavEvent
    data class PaneFocused(val pane: Pane) : NavEvent
    data object OpenCollection : NavEvent
    data class Open(val overlay: Overlay) : NavEvent
    data object CloseOverlay : NavEvent
    data object EffectConsumed : NavEvent

    /** The shown pane list changed (a feature toggled, the last pin removed…). */
    data class PanesChanged(val panes: List<Pane>) : NavEvent
}

const val HOME_DOUBLE_PRESS_MS = 400L

private val NavState.isCleanHome: Boolean
    get() = overlays.isEmpty() && screen == Screen.DASHBOARD && pane == Pane.HOME

fun reduce(s: NavState, e: NavEvent): NavState = when (e) {
    // Back never finishes the launcher: overlay, then collection, then side pane, then nothing.
    NavEvent.Back -> when {
        s.overlays.isNotEmpty() -> s.copy(overlays = s.overlays.dropLast(1))
        s.screen == Screen.COLLECTION -> s.copy(screen = Screen.DASHBOARD)
        // Focus is still inside the side pane; the epoch moves it back onto the hero.
        s.pane != Pane.HOME -> s.copy(pane = Pane.HOME, homeFocusEpoch = s.homeFocusEpoch + 1)
        else -> s
    }

    is NavEvent.HomePressed -> {
        val sinceLast = e.atMs - s.lastHomePressMs
        if (s.lastHomePressMs >= 0 && sinceLast in 0..HOME_DOUBLE_PRESS_MS) {
            s.copy(
                screen = Screen.DASHBOARD, pane = Pane.HOME, overlays = emptyList(),
                effect = NavEffect.LaunchPreviousApp, lastHomePressMs = -1L,
            )
        } else if (s.isCleanHome && e.wasVisible) {
            s.copy(overlays = listOf(Overlay.Guide), lastHomePressMs = e.atMs)
        } else {
            s.copy(
                screen = Screen.DASHBOARD, pane = Pane.HOME, overlays = emptyList(),
                homeFocusEpoch = s.homeFocusEpoch + 1, lastHomePressMs = e.atMs,
            )
        }
    }

    // Bumpers only move the dashboard when nothing covers it, and only between panes that are shown.
    is NavEvent.ShiftPane ->
        if (s.screen != Screen.DASHBOARD || s.overlays.isNotEmpty()) s
        else {
            val from = s.panes.indexOf(s.pane).takeIf { it >= 0 } ?: s.panes.indexOf(Pane.HOME)
            s.copy(pane = s.panes[(from + e.delta).coerceIn(0, s.panes.lastIndex)])
        }

    is NavEvent.PaneFocused -> if (e.pane in s.panes) s.copy(pane = e.pane) else s

    is NavEvent.PanesChanged -> {
        val panes = (e.panes + Pane.HOME).distinct().sortedBy { it.ordinal }
        // The user was on a pane that just vanished: land on Home with the hero focused, never on an invisible pane.
        if (s.pane in panes) s.copy(panes = panes)
        else s.copy(panes = panes, pane = Pane.HOME, homeFocusEpoch = s.homeFocusEpoch + 1)
    }

    NavEvent.OpenCollection -> s.copy(screen = Screen.COLLECTION, overlays = emptyList())

    // Re-opening an overlay already on the stack moves it to the top instead of duplicating it.
    is NavEvent.Open -> s.copy(overlays = s.overlays.filter { it != e.overlay } + e.overlay)

    NavEvent.CloseOverlay -> s.copy(overlays = s.overlays.dropLast(1))

    NavEvent.EffectConsumed -> s.copy(effect = null)
}
