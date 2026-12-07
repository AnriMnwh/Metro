package app.metro.launcher.ui.dashboard

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey

/** What the Home pane shows. [hero] is null only when no visible app is installed. */
data class HomeContent(
    val hero: AppEntry?,
    /** At most [HomeModel.RECENTS], newest first, never containing [hero] or a duplicate. */
    val recents: List<AppEntry>,
    /** At most [HomeModel.HOME_PINS], in pin order (index 0 = front). */
    val homePins: List<AppEntry>,
)

object HomeModel {
    const val RECENTS = 5
    const val HOME_PINS = 3

    /**
     * Hero and recents come from launch history, skipping uninstalled and hidden apps; the hero is the newest. A short
     * history is topped up with the most recently installed visible apps not already shown, so no slot is a
     * placeholder. Home pins follow the pin order and skip uninstalled apps only (a pinned app stays visible when
     * hidden).
     */
    fun build(apps: List<AppEntry>, recents: List<AppKey>, pins: List<AppKey>, hidden: Set<AppKey>): HomeContent {
        val wanted = 1 + RECENTS
        val byKey = apps.associateBy { it.key }
        val shown = recents.asSequence()
            .distinct()
            .filter { it !in hidden }
            .mapNotNull { byKey[it] }
            .take(wanted)
            .toMutableList()
        if (shown.size < wanted) {
            val taken = shown.mapTo(HashSet()) { it.key }
            apps.asSequence()
                .filter { it.key !in hidden && it.key !in taken }
                .sortedByDescending { it.firstInstallTime }
                .take(wanted - shown.size)
                .toCollection(shown)
        }
        val homePins = pins.asSequence()
            .distinct()
            .mapNotNull { byKey[it] }
            .take(HOME_PINS)
            .toList()
        return HomeContent(hero = shown.firstOrNull(), recents = shown.drop(1), homePins = homePins)
    }
}
