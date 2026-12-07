package app.metro.launcher.ui.guide

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.metro.launcher.core.InGameMode
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutSection
import app.metro.launcher.ui.components.FlyoutToggle
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost

/**
 * Developer switches, reached after seven presses of A on the version row: the in-game memory mode and the key
 * overlay. "Hide internal tools" locks the page again and turns the overlay off; the memory mode stays as chosen.
 */
@Composable
internal fun InternalPage(
    prefs: LauncherPrefs,
    update: (transform: (LauncherPrefs) -> LauncherPrefs) -> Unit,
    onLocked: () -> Unit,
) {
    FlyoutSection("While a game runs")
    FlyoutChoice(
        label = "In-game memory",
        options = listOf(InGameMode.WARM to "Warm", InGameMode.DEEP to "Deep"),
        selected = prefs.inGameMode,
    ) { mode -> update { it.copy(inGameMode = mode) } }
    FlyoutNote(
        "Five seconds after Metro leaves the screen, Warm keeps the screen and its tiles for a fast return and frees " +
            "other images; Deep frees everything. Scripts can also set it with the launch extra " +
            "metro.inGameMode=warm|deep.",
    )

    FlyoutSection("Input")
    FlyoutToggle("Key overlay", prefs.keyOverlay) { on -> update { it.copy(keyOverlay = on) } }
    FlyoutNote("Shows the last key code and its device, for mapping controller buttons.")

    FlyoutSection("Internal tools")
    FlyoutItem(MetroIcons.EyeOff, "Hide internal tools") {
        update { it.copy(internalTools = false, keyOverlay = false) }
        onLocked()
    }
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun InternalPagePreview() = PreviewHost { LauncherSettingsFlyoutAt(SettingsPage.INTERNAL) {} }
