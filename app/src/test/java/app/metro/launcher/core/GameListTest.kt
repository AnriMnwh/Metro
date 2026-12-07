package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameListTest {
    private val byLabel = Comparator<AppEntry> { a, b -> a.label.compareTo(b.label) }.thenBy { it.key.value }

    private fun app(label: String, pkg: String = label.lowercase().replace(" ", ".")) = AppEntry(
        key = AppKey("$pkg/.Main"),
        packageName = pkg,
        label = label,
        isSystem = false,
        isGame = false,
        firstInstallTime = 0,
        lastUpdateTime = 0,
    )

    private fun rom(label: String, path: String) = AppEntry(
        key = romKey("switch", path)!!,
        packageName = "",
        label = label,
        isSystem = false,
        isGame = true,
        firstInstallTime = 0,
        lastUpdateTime = 0,
        rom = RomRef("switch", 42, "dev.eden.eden_emulator"),
    )

    /** Bug: an `org.nx2a.*` port is not a game. */
    @Test fun portPrefixesMakeAppsGames() {
        val apps = listOf(app("Metro", "app.metro.launcher"), app("Sample Port", "org.nx2a.sampleport"))
        val merged = mergeGames(apps.sortedWith(byLabel), emptyList(), listOf("org.nx2a.*"), byLabel)
        assertTrue(merged.single { it.packageName == "org.nx2a.sampleport" }.isGame)
        assertTrue(!merged.single { it.packageName == "app.metro.launcher" }.isGame)
    }

    /** Bug: the merge breaks comparator order. */
    @Test fun mergeKeepsOrder() {
        val apps = listOf(app("Aurora"), app("Chord"), app("Zip")).sortedWith(byLabel)
        val roms = listOf(rom("Banjo", "Banjo.nsp"), rom("Cellar", "Cellar.nsp")).sortedWith(byLabel)
        val merged = mergeGames(apps, roms, emptyList(), byLabel)
        assertEquals(listOf("Aurora", "Banjo", "Cellar", "Chord", "Zip"), merged.map { it.label })
        assertEquals(merged, merged.sortedWith(byLabel))
    }

    /** Bug: a ROM key collides with an app key. */
    @Test fun romWithAnAppKeyIsDropped() {
        val app = app("Game", "a.b")
        val clash = AppEntry(
            key = app.key,
            packageName = "",
            label = "Game",
            isSystem = false,
            isGame = true,
            firstInstallTime = 0,
            lastUpdateTime = 0,
            rom = RomRef("switch", 1, "pkg"),
        )
        val merged = mergeGames(listOf(app), listOf(clash), emptyList(), byLabel)
        assertEquals(listOf(app), merged)

        val dup = rom("Game", "Game.nsp")
        assertEquals(1, mergeGames(emptyList(), listOf(dup, dup), emptyList(), byLabel).size)
    }
}
