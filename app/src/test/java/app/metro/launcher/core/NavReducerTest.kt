package app.metro.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavReducerTest {
    private val menu = Overlay.AppMenu(AppKey("pkg/.Main"))

    private fun run(start: NavState, vararg events: NavEvent) = events.fold(start) { s, e -> reduce(s, e) }

    /** Bug: B closes the wrong layer, skips a layer, or exits the launcher at the root. */
    @Test
    fun backUnwindsOneLayerAtATimeAndNeverLeavesHome() {
        val start = NavState(screen = Screen.COLLECTION, pane = Pane.PINS, overlays = listOf(Overlay.Guide, menu))
        val expected = listOf(
            start.copy(overlays = listOf(Overlay.Guide)),
            start.copy(overlays = emptyList()),
            start.copy(overlays = emptyList(), screen = Screen.DASHBOARD),
            NavState(pane = Pane.HOME, homeFocusEpoch = 1),
            NavState(pane = Pane.HOME, homeFocusEpoch = 1),
            NavState(pane = Pane.HOME, homeFocusEpoch = 1),
        )
        var s = start
        expected.forEachIndexed { i, want ->
            s = reduce(s, NavEvent.Back)
            assertEquals("after Back #${i + 1}", want, s)
        }
    }

    /** Bug: Home from a flyout, the collection or a side pane leaves something open or the hero unfocused. */
    @Test
    fun homeResetsEverythingAndRefocusesHero() {
        val cases = listOf(
            NavState(overlays = listOf(menu)),
            NavState(screen = Screen.COLLECTION, overlays = listOf(Overlay.Guide)),
            NavState(pane = Pane.STORE),
            NavState(pane = Pane.PINS, overlays = listOf(Overlay.Guide, Overlay.LauncherSettings)),
        )
        for (start in cases) {
            val s = reduce(start, NavEvent.HomePressed(wasVisible = true, atMs = 10_000))
            assertEquals("from $start", NavState(homeFocusEpoch = 1, lastHomePressMs = 10_000), s)
        }
    }

    /** Bug: Home on a clean Home does nothing visible, or returning from an app opens the Guide instead of focusing the hero. */
    @Test
    fun homeOnCleanHomeOpensGuideOnlyWhenVisible() {
        assertEquals(
            NavState(overlays = listOf(Overlay.Guide), lastHomePressMs = 5_000),
            reduce(NavState(), NavEvent.HomePressed(wasVisible = true, atMs = 5_000)),
        )
        assertEquals(
            NavState(homeFocusEpoch = 1, lastHomePressMs = 5_000),
            reduce(NavState(), NavEvent.HomePressed(wasVisible = false, atMs = 5_000)),
        )
    }

    /** Bug: a quick double press fails to jump to the previous app, leaves the Guide over Home, or fires on slow presses. */
    @Test
    fun doublePressWithinWindowLaunchesPreviousApp() {
        val first = NavEvent.HomePressed(wasVisible = true, atMs = 1_000)
        val cases = listOf(
            1_000L + HOME_DOUBLE_PRESS_MS to true,
            1_000L + HOME_DOUBLE_PRESS_MS + 1 to false,
        )
        for ((secondAt, expectLaunch) in cases) {
            val s = run(NavState(pane = Pane.PINS), first, NavEvent.HomePressed(wasVisible = true, atMs = secondAt))
            if (expectLaunch) {
                assertEquals(
                    "second press at $secondAt",
                    NavState(homeFocusEpoch = 1, lastHomePressMs = -1L, effect = NavEffect.LaunchPreviousApp),
                    s,
                )
                assertNull(reduce(s, NavEvent.EffectConsumed).effect)
            } else {
                assertEquals(
                    "second press at $secondAt",
                    NavState(homeFocusEpoch = 1, overlays = listOf(Overlay.Guide), lastHomePressMs = secondAt),
                    s,
                )
            }
        }
        // A third quick press after a double press starts a new sequence rather than chaining another launch: it is an
        // ordinary press on a clean Home (Guide, no effect) and becomes the first press of the next pair.
        val tripled = run(
            NavState(), first, NavEvent.HomePressed(true, 1_100), NavEvent.EffectConsumed, NavEvent.HomePressed(true, 1_200),
        )
        assertEquals(NavState(overlays = listOf(Overlay.Guide), lastHomePressMs = 1_200), tripled)
    }

    /** Bug: bumpers move the dashboard under an open flyout, run off either end, or land on a pane that is switched off. */
    @Test
    fun shiftPaneStepsThroughShownPanesOnly() {
        val shown = NavState(panes = listOf(Pane.PINS, Pane.HOME, Pane.STORE))
        assertEquals(Pane.STORE, reduce(shown, NavEvent.ShiftPane(1)).pane)
        assertEquals(Pane.STORE, run(shown, NavEvent.ShiftPane(1), NavEvent.ShiftPane(1)).pane)
        assertEquals(Pane.PINS, run(shown, NavEvent.ShiftPane(-1), NavEvent.ShiftPane(-1)).pane)
        val noPins = NavState(panes = listOf(Pane.HOME, Pane.ACTIVITY))
        assertEquals(Pane.HOME, reduce(noPins, NavEvent.ShiftPane(-1)).pane)
        assertEquals(Pane.HOME, reduce(shown.copy(overlays = listOf(Overlay.Guide)), NavEvent.ShiftPane(1)).pane)
    }

    /** Bug: a pane removed while focused (feature switched off, last pin removed) leaves the user on an invisible pane. */
    @Test
    fun removingTheCurrentPaneLandsOnHomeWithHeroFocused() {
        val onActivity = NavState(pane = Pane.ACTIVITY)
        val removed = reduce(onActivity, NavEvent.PanesChanged(listOf(Pane.PINS, Pane.HOME, Pane.STORE)))
        assertEquals(Pane.HOME, removed.pane)
        assertEquals(1, removed.homeFocusEpoch)
        assertEquals(listOf(Pane.PINS, Pane.HOME, Pane.STORE), removed.panes)
        // Another pane going away leaves the user where they are.
        val kept = reduce(onActivity, NavEvent.PanesChanged(listOf(Pane.HOME, Pane.ACTIVITY)))
        assertEquals(Pane.ACTIVITY, kept.pane)
        assertEquals(0, kept.homeFocusEpoch)
        // Home can never be dropped from the strip.
        assertEquals(listOf(Pane.HOME, Pane.STORE), reduce(NavState(), NavEvent.PanesChanged(listOf(Pane.STORE))).panes)
    }
}
