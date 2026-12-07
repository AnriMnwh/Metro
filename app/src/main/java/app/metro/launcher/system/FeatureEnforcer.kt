package app.metro.launcher.system

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.isOn
import app.metro.launcher.core.isOnWithParent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Applies the system side of "off = fully gone":
 * - the notification listener component is enabled only while `notifications` or `now_playing` is on, and is asked
 *   to rebind each time Metro becomes visible (it unbinds itself on leaving);
 * - switching `play_stats` off deletes the stats file ([wipeStats]); switching it back on folds again ([reloadStats]);
 * - the in-game Guide accessibility service component is enabled only while `in_game_guide` is on. Disabling it makes
 *   the system unbind it and drop it from the enabled accessibility list, so On again needs a fresh grant;
 * - switching `store_online` / `news` off deletes that area's cached feeds, `game_art` off deletes the downloaded art
 *   (never the key), and the image cache goes when none of `store_online`, `news`, `game_art` is on. Each wipe goes
 *   through the live instance when one was built, else deletes the files without building anything;
 * - switching `roms` off deletes the ROM index and launch log (the persisted root grants and choices stay).
 */
class FeatureEnforcer(
    context: Context,
    private val prefs: Flow<LauncherPrefs>,
    private val visible: StateFlow<Boolean>,
    private val wipeStats: suspend () -> Unit,
    private val reloadStats: suspend () -> Unit,
    private val wipeContent: suspend (ContentArea) -> Unit,
    private val wipeImages: suspend () -> Unit,
    private val wipeArt: suspend () -> Unit,
    private val wipeRoms: suspend () -> Unit,
    private val listenerVisible: Flow<Boolean> = visible,
    private val extraListenerWanted: Flow<Boolean> = flowOf(false),
) {
    private val app = context.applicationContext
    private val listener = ComponentName(app, MetroNotificationListener::class.java)
    private val guideService = ComponentName(app, "app.metro.launcher.guide.MetroGuideService")

    fun start(scope: CoroutineScope) {
        // Now playing only works inside What's on (its parent), so it keeps the listener only while that is on too.
        // Phone Start / Unified Live Tiles can also request keeping the shared listener enabled.
        val handheldListenerWanted = prefs.map { it.isOn(Feature.NOTIFICATIONS) || it.isOnWithParent(Feature.NOW_PLAYING) }.distinctUntilChanged()
        val wanted = combine(handheldListenerWanted, extraListenerWanted) { hh, extra -> hh || extra }.distinctUntilChanged()
        scope.launch(Dispatchers.Default) {
            combine(listenerVisible, wanted) { v, w -> v && w }
                .distinctUntilChanged()
                .filter { it }
                .collect { rebind() }
        }
        scope.launch(Dispatchers.Default) {
            var prevListener: Boolean? = null
            wanted.collect { listenerOn ->
                if (listenerOn != prevListener) {
                    prevListener = listenerOn
                    setEnabled(listener, listenerOn)
                }
            }
        }
        scope.launch(Dispatchers.Default) {
            var prevGuide: Boolean? = null
            var prevStats: Boolean? = null
            var prevStore: Boolean? = null
            var prevNews: Boolean? = null
            var prevArt: Boolean? = null
            var prevRoms: Boolean? = null
            var prevImages: Boolean? = null
            prefs.collect { p ->
                val guideOn = p.isOn(Feature.IN_GAME_GUIDE) || p.autoOpenOnController
                if (guideOn != prevGuide) {
                    prevGuide = guideOn
                    setEnabled(guideService, guideOn)
                }
                val statsOn = p.isOn(Feature.PLAY_STATS)
                if (statsOn != prevStats) {
                    val first = prevStats == null
                    prevStats = statsOn
                    if (!statsOn) wipeStats() else if (!first) reloadStats()
                }
                val storeOn = p.isOn(Feature.STORE_ONLINE)
                if (storeOn != prevStore) {
                    prevStore = storeOn
                    if (!storeOn) wipeContent(ContentArea.STORE)
                }
                val newsOn = p.isOn(Feature.NEWS)
                if (newsOn != prevNews) {
                    prevNews = newsOn
                    if (!newsOn) wipeContent(ContentArea.WHATS_ON)
                }
                val artOn = p.isOn(Feature.GAME_ART)
                if (artOn != prevArt) {
                    prevArt = artOn
                    if (!artOn) wipeArt()
                }
                val romsOn = p.isOn(Feature.ROMS)
                if (romsOn != prevRoms) {
                    prevRoms = romsOn
                    if (!romsOn) wipeRoms()
                }
                val imagesOn = storeOn || newsOn || artOn
                if (imagesOn != prevImages) {
                    prevImages = imagesOn
                    if (!imagesOn) wipeImages()
                }
            }
        }
    }

    private fun setEnabled(component: ComponentName, on: Boolean) {
        val pm = app.packageManager
        val target = if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (pm.getComponentEnabledSetting(component) != target) {
            pm.setComponentEnabledSetting(component, target, PackageManager.DONT_KILL_APP)
        }
    }

    /** Needs notification access; without it there is nothing to bind. */
    private fun rebind() {
        val granted = runCatching {
            app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener)
        }.getOrDefault(false)
        if (granted) runCatching { NotificationListenerService.requestRebind(listener) }
    }

    companion object {
        /** Deletes an area's cached feeds (`<AREA>_*` in `cacheDir/content`) without building the repository. */
        fun deleteContentFiles(context: Context, area: ContentArea) {
            File(context.cacheDir, "content").listFiles { f -> f.name.startsWith(area.name + "_") }?.forEach { it.delete() }
        }

        /** Deletes `cacheDir/img` without building the cache. */
        fun deleteImageFiles(context: Context) {
            File(context.cacheDir, "img").deleteRecursively()
        }

        /** Deletes `filesDir/art`; the key in `noBackupFilesDir/sgdb.key` stays. */
        fun deleteArtFiles(context: Context) {
            File(context.filesDir, "art").deleteRecursively()
        }
    }
}
