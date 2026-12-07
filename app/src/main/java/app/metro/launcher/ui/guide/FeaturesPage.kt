package app.metro.launcher.ui.guide

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.tooling.preview.Preview
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.description
import app.metro.launcher.core.isOn
import app.metro.launcher.core.switched
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutToggle
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost

/**
 * Every [Feature] as a two-line on/off row (title, then summary, dependency and what Off deletes), in declaration
 * order. A child is dimmed and locked while its parent is off. Switching off a feature that deletes data opens a
 * confirm page ([confirming] non-null) whose focus starts on Cancel; the host routes B there to [onConfirming] null.
 * Nothing here asks for a permission, each feature does that on first use.
 */
@Composable
internal fun FeaturesPage(
    prefs: LauncherPrefs,
    update: (transform: (LauncherPrefs) -> LauncherPrefs) -> Unit,
    confirming: Feature?,
    onConfirming: (Feature?) -> Unit,
) {
    val isRp6 = LocalAppGraph.current.isRp6
    val features = remember(isRp6) { Feature.entries.filter { isRp6 || it != Feature.RETROID_CONTROLS } }
    val rows = remember(features) { features.associateWith { FocusRequester() } }
    val cancel = remember { FocusRequester() }
    val last = remember { arrayOf<Feature?>(null) }
    // The page swap removes the focused row: Cancel on the confirm page, the feature's own row on the way back.
    LaunchedEffect(confirming) {
        val back = last[0]
        last[0] = confirming
        if (confirming == null && back == null) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching { if (confirming != null) cancel.requestFocus() else rows.getValue(back!!).requestFocus() }
    }

    if (confirming != null) {
        FlyoutNote("Turn off ${confirming.title}? This deletes ${confirming.deletes}.")
        FlyoutItem(MetroIcons.Trash, "Turn off") {
            update { it.switched(confirming, on = false, confirmed = true) ?: it }
            onConfirming(null)
        }
        Box(Modifier.focusRequester(cancel)) {
            FlyoutItem(MetroIcons.Previous, "Cancel") { onConfirming(null) }
        }
        return
    }

    FlyoutNote("Turn off features you don't use.")
    features.forEach { feature ->
        val enabled = feature.parent?.let(prefs::isOn) ?: true
        FlyoutToggle(
            feature.title,
            prefs.isOn(feature),
            summary = feature.description(),
            enabled = enabled,
            modifier = Modifier.focusRequester(rows.getValue(feature)),
        ) { on ->
            if (!on && feature.deletes != null) {
                onConfirming(feature)
            } else {
                update { it.switched(feature, on) ?: it }
            }
        }
    }
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun FeaturesPagePreview() = PreviewHost { LauncherSettingsFlyoutAt(SettingsPage.FEATURES) {} }
