package app.metro.launcher.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.featureOn
import app.metro.launcher.core.gate
import app.metro.launcher.core.isOn
import app.metro.launcher.ui.dashboard.ChromeState
import app.metro.launcher.ui.dashboard.PaneSpec
import app.metro.launcher.ui.dashboard.panes.rememberActivityPane
import app.metro.launcher.ui.dashboard.panes.rememberWhatsOnPane
import app.metro.launcher.ui.dashboard.rememberCorePanes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The dashboard's panes: the core ones (Pins, Home, Store) plus Activity and What's on, each present only while its
 * feature is on and it has something to show. Empty until the core panes have loaded, so a half-built strip never
 * shows; the shell sorts the list into strip order.
 */
@Composable
fun rememberDashboardPanes(onEvent: (NavEvent) -> Unit): List<PaneSpec> {
    val core = rememberCorePanes(onEvent)
    val activity = rememberActivityPane(onEvent)
    val whatsOn = rememberWhatsOnPane(onEvent)
    return remember(core, activity, whatsOn) {
        if (core.isEmpty()) core else core + listOfNotNull(activity, whatsOn)
    }
}

/**
 * Top-left chrome from the prefs: the profile name and picture, the score while play stats are on (through [gate], so
 * the stats source is never built while off), and the notification square only while notifications are on.
 * [prefs] is read inside derived state, so only the fields used here recompose the chrome.
 */
@Composable
fun rememberChromeState(prefs: () -> LauncherPrefs, onEvent: (NavEvent) -> Unit): ChromeState {
    val graph = LocalAppGraph.current
    val emit by rememberUpdatedState(onEvent)
    val fields by remember { derivedStateOf { prefs().let { ChromeFields(it.profileName, it.profilePictureVersion, it.isOn(Feature.NOTIFICATIONS)) } } }
    val score by remember(graph) {
        gate<Int?>(graph.settings.prefs.featureOn(Feature.PLAY_STATS), null) { graph.stats.snapshot.map { it?.score } }
    }.collectAsStateWithLifecycle(initialValue = null)
    val picture by produceState<ImageBitmap?>(null, graph, fields.pictureVersion) {
        val file = graph.profile.pictureFile
        value = withContext(Dispatchers.IO) {
            // 256 px on disk, 54 px on screen: a quarter-size decode is plenty.
            file.takeIf { it.isFile }
                ?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = PICTURE_SAMPLE }) }
                ?.asImageBitmap()
        }
    }
    return remember(fields, score, picture) {
        ChromeState(
            profileName = fields.name,
            picture = picture,
            score = score,
            showNotifications = fields.notifications,
            onProfile = { emit(NavEvent.Open(Overlay.LauncherSettings)) },
        )
    }
}

private data class ChromeFields(val name: String, val pictureVersion: Int, val notifications: Boolean)

private const val PICTURE_SAMPLE = 4
