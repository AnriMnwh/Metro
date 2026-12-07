package app.metro.launcher.ui.guide

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.RetroidControl
import app.metro.launcher.core.RetroidSetting
import app.metro.launcher.core.RetroidValue
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutSection
import app.metro.launcher.ui.components.FlyoutToggle
import kotlinx.coroutines.launch

/**
 * The RETROID section of the Guide. Call only when the Retroid controls feature is on: this is the only place that
 * touches `graph.retroid`. Renders nothing while the supported-controls list is empty.
 */
@Composable
internal fun ColumnScope.RetroidRows(host: GuideHost) {
    val graph = LocalAppGraph.current
    val retroid = graph.retroid
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { retroid.refresh() }
    val settings by retroid.settings.collectAsStateWithLifecycle()
    if (settings.isEmpty()) return

    fun apply(value: RetroidValue) {
        scope.launch { if (!retroid.set(value)) host.leave { graph.perf.openVendorUi() } }
    }

    FlyoutSection("Retroid")
    for (setting in settings) {
        if (setting.isOffOn()) {
            FlyoutToggle(setting.control.title, checked = setting.current == setting.options[1]) { on ->
                apply(setting.options[if (on) 1 else 0])
            }
            if (setting.control == RetroidControl.BYPASS_CHARGING) FlyoutNote("Only while the screen is on")
        } else {
            FlyoutChoice(
                label = setting.control.title,
                options = setting.options.map { it to it.label },
                selected = setting.current,
            ) { apply(it) }
        }
    }
}

private fun RetroidSetting.isOffOn() =
    options.size == 2 && options[0].label == "Off" && options[1].label == "On"
