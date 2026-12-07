package app.metro.launcher.ui.collection

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.RomRef
import app.metro.launcher.core.statsId
import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionModelTest {
    private fun app(name: String, game: Boolean = false, installed: Long = 0) =
        AppEntry(AppKey("p.$name/.M"), "p.$name", name, false, game, installed, installed)

    private fun rom(name: String, size: Long) =
        AppEntry(AppKey("rom:switch/$name"), "", name, false, true, 0, 0, RomRef("switch", size, "p.eden"))

    private val a = app("alpha", game = true, installed = 10)
    private val b = app("beta", installed = 30)
    private val c = app("gamma", installed = 20)
    private val all = listOf(a, b, c)

    private fun run(
        filter: CollectionFilter = CollectionFilter.ALL,
        sort: CollectionSort = CollectionSort.NAME,
        hidden: Set<AppKey> = emptySet(),
        overrides: Map<AppKey, Boolean> = emptyMap(),
        recents: List<AppKey> = emptyList(),
        sizes: Map<String, Long> = emptyMap(),
        playedMs: Map<String, Long> = emptyMap(),
        apps: List<AppEntry> = all,
    ) = CollectionModel.items(apps, filter, sort, hidden, overrides, recents, sizes, playedMs).map { it.label }

    /** Bug: a hidden app leaks into All/Games/Apps, or is missing from Hidden. */
    @Test fun hiddenAppsOnlyInHidden() {
        val hidden = setOf(a.key)
        assertEquals(listOf("beta", "gamma"), run(CollectionFilter.ALL, hidden = hidden))
        assertEquals(emptyList<String>(), run(CollectionFilter.GAMES, hidden = hidden))
        assertEquals(listOf("alpha"), run(CollectionFilter.HIDDEN, hidden = hidden))
    }

    /** Bug: the user's Mark as game/app override is ignored by the filters. */
    @Test fun overrideBeatsCategory() {
        val overrides = mapOf(a.key to false, c.key to true)
        assertEquals(listOf("gamma"), run(CollectionFilter.GAMES, overrides = overrides))
        assertEquals(listOf("alpha", "beta"), run(CollectionFilter.APPS, overrides = overrides))
    }

    /** Bug: size sort without sizes (no usage access) crashes or scrambles; missing sizes must go last by name. */
    @Test fun sizeSort() {
        assertEquals(listOf("alpha", "beta", "gamma"), run(sort = CollectionSort.SIZE))
        assertEquals(
            listOf("gamma", "alpha", "beta"),
            run(sort = CollectionSort.SIZE, sizes = mapOf("p.gamma" to 500L, "p.alpha" to 100L)),
        )
    }

    /** Bug: last-used ignores recents order or puts never-used apps first. */
    @Test fun lastUsedAndDateAdded() {
        assertEquals(listOf("gamma", "beta", "alpha"), run(sort = CollectionSort.LAST_USED, recents = listOf(c.key, b.key)))
        assertEquals(listOf("beta", "gamma", "alpha"), run(sort = CollectionSort.DATE_ADDED))
    }

    /** Bug: a ROM (isGame, empty package) appears under Apps, or is dropped from Games. */
    @Test fun romsAreGamesAndNeverApps() {
        val zeta = rom("zeta", 10)
        assertEquals(listOf("alpha", "zeta"), run(CollectionFilter.GAMES, apps = all + zeta))
        assertEquals(listOf("beta", "gamma"), run(CollectionFilter.APPS, apps = all + zeta))
    }

    /** Bug: Most played puts unplayed games first, or ignores recorded time. */
    @Test fun mostPlayedPutsPlayedGamesFirstThenName() {
        assertEquals(listOf("alpha", "beta", "gamma"), run(sort = CollectionSort.MOST_PLAYED))
        assertEquals(
            listOf("gamma", "beta", "alpha"),
            run(sort = CollectionSort.MOST_PLAYED, playedMs = mapOf(c.statsId to 9_000L, b.statsId to 5_000L)),
        )
    }

    /** Bug: Size sort ignores ROM sizes, so every ROM sorts as missing and drops below the smallest app. */
    @Test fun sizeSortUsesRomSize() {
        val zeta = rom("zeta", 1_000)
        assertEquals(
            listOf("zeta", "gamma", "alpha", "beta"),
            run(sort = CollectionSort.SIZE, sizes = mapOf("p.gamma" to 500L, "p.alpha" to 100L), apps = all + zeta),
        )
    }
}
