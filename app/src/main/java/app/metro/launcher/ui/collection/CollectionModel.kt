package app.metro.launcher.ui.collection

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.statsId
import java.text.Collator

enum class CollectionFilter(val label: String) { GAMES("Games"), APPS("Apps"), ALL("All"), HIDDEN("Hidden") }

enum class CollectionSort(val label: String) {
    NAME("Name"), LAST_USED("Last used"), MOST_PLAYED("Most played"), DATE_ADDED("Date added"), SIZE("Size")
}

/** The effective game flag: the user's override, else the app's own category. */
fun isGame(entry: AppEntry, overrides: Map<AppKey, Boolean>): Boolean = overrides[entry.key] ?: entry.isGame

object CollectionModel {
    /**
     * @param sizes bytes by package name; apps without an entry sort last under [CollectionSort.SIZE].
     * @param recents newest first.
     * @param playedMs all-time play time by [statsId]; games without an entry (never played) sort last under
     *   [CollectionSort.MOST_PLAYED].
     */
    fun items(
        apps: List<AppEntry>,
        filter: CollectionFilter,
        sort: CollectionSort,
        hidden: Set<AppKey>,
        overrides: Map<AppKey, Boolean>,
        recents: List<AppKey>,
        sizes: Map<String, Long>,
        playedMs: Map<String, Long> = emptyMap(),
    ): List<AppEntry> {
        val filtered = apps.filter {
            val isHidden = it.key in hidden
            when (filter) {
                CollectionFilter.HIDDEN -> isHidden
                CollectionFilter.ALL -> !isHidden
                CollectionFilter.GAMES -> !isHidden && isGame(it, overrides)
                CollectionFilter.APPS -> !isHidden && !isGame(it, overrides)
            }
        }
        val collator = Collator.getInstance()
        val byName = Comparator<AppEntry> { a, b ->
            collator.compare(a.label, b.label).takeIf { it != 0 } ?: a.key.value.compareTo(b.key.value)
        }
        val comparator: Comparator<AppEntry> = when (sort) {
            CollectionSort.NAME -> byName
            CollectionSort.LAST_USED -> {
                val rank = HashMap<AppKey, Int>().also { m -> recents.forEachIndexed { i, k -> m.putIfAbsent(k, i) } }
                compareBy<AppEntry> { rank[it.key] ?: Int.MAX_VALUE }.then(byName)
            }
            CollectionSort.MOST_PLAYED -> compareByDescending<AppEntry> { playedMs[it.statsId] ?: 0L }.then(byName)
            CollectionSort.DATE_ADDED -> compareByDescending<AppEntry> { it.firstInstallTime }.then(byName)
            // A ROM's size comes from its document, not the package manager.
            CollectionSort.SIZE -> compareByDescending<AppEntry> { it.rom?.sizeBytes ?: sizes[it.packageName] ?: -1L }.then(byName)
        }
        return filtered.sortedWith(comparator)
    }
}
