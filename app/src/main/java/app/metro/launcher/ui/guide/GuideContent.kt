package app.metro.launcher.ui.guide

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.FanMode
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.PerfMode
import app.metro.launcher.core.PerfSupport
import app.metro.launcher.core.SnapSupport
import app.metro.launcher.core.isOn
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutSlider
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.snap.SIDE_BY_SIDE
import app.metro.launcher.unified.HandheldLiveHubKind
import app.metro.launcher.unified.LocalUnifiedBridge
import kotlinx.coroutines.launch

/** Where the quick-settings rows are shown: the launcher's flyout, or the accessibility overlay over a game. */
enum class GuideContext { LAUNCHER, IN_GAME }

class GuideHost(
    val context: GuideContext,
    /** IN_GAME: removes the overlay first, then runs [then]. LAUNCHER: runs [then]. */
    val leave: (then: () -> Unit) -> Unit,
    /** LAUNCHER only; null hides the Launcher settings, Notification centre, side-by-side and set-up rows. */
    val openOverlay: ((Overlay) -> Unit)?,
)

/**
 * The quick-settings rows shared by the launcher Guide and the in-game Guide. Rows that start another screen go
 * through [GuideHost.leave].
 */
@Composable
fun ColumnScope.GuideContent(host: GuideHost) {
    val graph = LocalAppGraph.current
    val device = graph.device
    val perf = graph.perf
    val scope = rememberCoroutineScope()
    val resume = rememberResumeTick()

    // brightness and volume are live StateFlows; only the performance state needs an explicit re-read.
    LaunchedEffect(Unit) { perf.refresh() }

    val prefs by graph.settings.prefs.collectAsStateWithLifecycle(LauncherPrefs())
    val support by perf.support.collectAsStateWithLifecycle()
    val mode by perf.mode.collectAsStateWithLifecycle()
    val fan by perf.fanMode.collectAsStateWithLifecycle()
    val brightness by device.brightness.collectAsStateWithLifecycle()
    val volume by device.volume.collectAsStateWithLifecycle()
    val canWrite = remember(resume) { device.canWriteSettings }
    val hasNotificationAccess = remember(resume) { graph.notifications.hasAccess }
    val guideEnabled = remember(resume) { graph.guide.isEnabled }
    val launcher = host.context == GuideContext.LAUNCHER
    val openOverlay = host.openOverlay

    if (canWrite) {
        FlyoutSlider(MetroIcons.Sun, "Brightness", brightness) { device.setBrightness(it) }
    } else {
        FlyoutItem(MetroIcons.Sun, "Allow brightness control") { host.leave { device.requestWriteSettings() } }
    }
    FlyoutSlider(MetroIcons.Volume, "Volume", volume) { device.setVolume(it) }

    if (support == PerfSupport.DIRECT) {
        FlyoutChoice(
            label = "Performance",
            options = listOf(PerfMode.STANDARD to "Standard", PerfMode.PERFORMANCE to "Performance", PerfMode.HIGH to "High"),
            selected = mode,
        ) { picked -> scope.launch { if (!perf.set(picked)) host.leave { perf.openVendorUi() } } }
        if (fan != null) {
            FlyoutChoice(
                label = "Fan",
                options = listOf(
                    FanMode.OFF to "Off", FanMode.QUIET to "Quiet", FanMode.SMART to "Smart", FanMode.SPORT to "Sport",
                ),
                selected = fan,
            ) { picked -> scope.launch { if (!perf.setFan(picked)) host.leave { perf.openVendorUi() } } }
        }
    }

    if (graph.isRp6 && prefs.isOn(Feature.RETROID_CONTROLS)) RetroidRows(host)

    // App switcher and side-by-side in launcher Quick settings (in-game Guide has its own top rows).
    if (launcher && openOverlay != null) {
        FlyoutItem(MetroIcons.Switcher, "App switcher") { openOverlay(Overlay.AppSwitcher) }
    }
    if (launcher && openOverlay != null && prefs.isOn(Feature.SNAP) && graph.snap.support != SnapSupport.NONE) {
        FlyoutItem(MetroIcons.Snap, SIDE_BY_SIDE) { openOverlay(Overlay.SnapPicker) }
    }
    FlyoutItem(MetroIcons.Wifi, "Wi-Fi") { host.leave { device.openWifiPanel() } }
    FlyoutItem(MetroIcons.Bluetooth, "Bluetooth") { host.leave { device.openBluetooth() } }
    if (!launcher) {
        FlyoutItem(MetroIcons.Bell, "Notifications") { host.leave { device.expandNotifications() } }
    } else if (openOverlay != null) {
        FlyoutItem(MetroIcons.Bell, "Notifications") {
            if (hasNotificationAccess) openOverlay(Overlay.NotificationCenter)
            else host.leave { graph.notifications.openAccessSettings() }
        }
    }
    if (launcher && openOverlay != null) {
        if (prefs.isOn(Feature.IN_GAME_GUIDE) && !guideEnabled) {
            FlyoutItem(MetroIcons.Gamepad, "Quick settings over games", "Open accessibility settings") {
                host.leave { graph.guide.openSettings() }
            }
            FlyoutNote(RESTRICTED_SETTINGS_NOTE)
        }
        FlyoutItem(MetroIcons.Palette, "Launcher settings") { openOverlay(Overlay.LauncherSettings) }
        val bridge = LocalUnifiedBridge.current
        if (bridge != null) {
            FlyoutItem(MetroIcons.Grid, "Live tiles & mode") {
                host.leave { bridge.onOpenLiveHub(HandheldLiveHubKind.LIVE_SETTINGS) }
            }
            FlyoutItem(MetroIcons.Phone, "Switch to Phone Start") {
                host.leave { bridge.onSwitchToPhone() }
            }
        }
    }
    FlyoutItem(MetroIcons.Settings, "All settings") { host.leave { device.openAndroidSettings() } }
}
