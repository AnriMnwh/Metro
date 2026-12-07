package app.metro.launcher.ui.dashboard

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class HomeModelTest {
    private fun app(name: String, installedAt: Long = 0L) =
        AppEntry(AppKey("p.$name/.Main"), "p.$name", name, false, false, installedAt, installedAt)

    private val a = app("a", 1)
    private val b = app("b", 2)
    private val c = app("c", 3)
    private val d = app("d", 4)
    private val e = app("e", 5)
    private val f = app("f", 6)
    private val g = app("g", 7)
    private val installed = listOf(a, b, c, d, e, f, g)

    // Bug: the hero also appears as the first recents tile, or the row overflows its five slots.
    @Test fun heroIsNotRepeatedInRecentsAndRowHoldsFive() {
        val home = HomeModel.build(installed, listOf(a, b, c, d, e, f, g).map { it.key }, emptyList(), emptySet())
        assertEquals(a, home.hero)
        assertEquals(listOf(b, c, d, e, f), home.recents)
    }

    // Bug: an uninstalled or hidden app is shown as the hero or in the recents row, directly or through the top-up.
    @Test fun uninstalledAndHiddenAppsNeverReachHeroOrRecents() {
        val gone = AppKey("p.gone/.Main")
        val home = HomeModel.build(installed, listOf(gone, a.key, b.key, c.key), emptyList(), hidden = setOf(a.key, g.key))
        assertEquals(b, home.hero)
        assertEquals(c, home.recents.first())
        val shown = listOfNotNull(home.hero) + home.recents
        assertFalse(shown.any { it.key == gone || it == a || it == g })
    }

    // Bug: after topping up a short history with the newest installs, the hero is duplicated in recents.
    @Test fun shortHistoryIsToppedUpWithNewestInstallsWithoutDuplicates() {
        // g is both the only launched app and the newest install.
        val home = HomeModel.build(installed, listOf(g.key), emptyList(), emptySet())
        assertEquals(g, home.hero)
        assertEquals(listOf(f, e, d, c, b), home.recents)

        val nothingLaunched = HomeModel.build(installed, emptyList(), emptyList(), emptySet())
        assertEquals(g, nothingLaunched.hero)
        assertEquals(listOf(f, e, d, c, b), nothingLaunched.recents)
    }

    // Bug: too few installed apps crashes the layout by assuming six entries.
    @Test fun fewAppsYieldFewerTiles() {
        val none = HomeModel.build(emptyList(), emptyList(), emptyList(), emptySet())
        assertNull(none.hero)
        assertEquals(emptyList<AppEntry>(), none.recents)

        val two = HomeModel.build(listOf(a, b), listOf(a.key), emptyList(), emptySet())
        assertEquals(a, two.hero)
        assertEquals(listOf(b), two.recents)
    }

    // Bug: home pins lose pin order, keep a ghost tile for an uninstalled app, or drop a pinned-but-hidden app.
    @Test fun homePinsKeepOrderSkipUninstalledAndKeepHidden() {
        val gone = AppKey("p.gone/.Main")
        val home = HomeModel.build(installed, emptyList(), listOf(d.key, gone, b.key, f.key, a.key), hidden = setOf(b.key))
        assertEquals(listOf(d, b, f), home.homePins)
    }
}
