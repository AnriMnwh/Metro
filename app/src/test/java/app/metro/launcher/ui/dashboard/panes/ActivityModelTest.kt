package app.metro.launcher.ui.dashboard.panes

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.GameStat
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.core.WeekTotal
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityModelTest {
    private val min = 60_000L

    // Bug: "Played 1 days", or a boundary day reads "Last played 0 weeks ago" / "7 days ago" instead of "1 week ago".
    @Test fun relativeAndPluralText() {
        val table = listOf(
            0L to "today", 1L to "yesterday", 2L to "2 days ago", 6L to "6 days ago", 7L to "1 week ago",
            13L to "1 week ago", 14L to "2 weeks ago", 29L to "4 weeks ago", 30L to "1 month ago", 65L to "2 months ago",
        )
        for ((days, expected) in table) assertEquals("$days days back", expected, ActivityModel.ago(days))
        assertEquals("Played 1 day", ActivityModel.playedDays(1))
        assertEquals("Played 14 days", ActivityModel.playedDays(14))
        assertEquals("1 streak day", ActivityModel.streakDays(1))
        assertEquals("No streak yet", ActivityModel.streakDays(0))
    }

    // Bug: "12h 0m" or "0h 40m" instead of "12h" / "40m"; 59 s shown as 1m.
    @Test fun durationText() {
        val table = listOf(0L to "0m", 59_999L to "0m", min to "1m", 40 * min to "40m", 60 * min to "1h", 760 * min to "12h 40m")
        for ((ms, expected) in table) assertEquals("$ms ms", expected, ActivityModel.duration(ms))
    }

    // Bug: a change under a minute shows "+0m", or a drop shows a plus sign.
    @Test fun weekChangeText() {
        assertEquals("+2h 5m from last week", ActivityModel.weekChange(185 * min, 60 * min))
        assertEquals("\u22121h from last week", ActivityModel.weekChange(60 * min, 120 * min))
        assertEquals("Same as last week", ActivityModel.weekChange(60 * min + 20_000, 60 * min))
    }

    private fun app(pkg: String) = AppEntry(AppKey("$pkg/.Main"), pkg, pkg, false, true, 0, 0)

    // Bug: a game that was uninstalled still gets a row (and a dead launch); an all-zero history draws an empty Playtime
    // section; a week bar is wider than its block or invisible for a little play; sections leave gaps when one collapses.
    @Test fun buildDropsUninstalledCollapsesEmptyAndScalesBars() {
        val snapshot = StatsSnapshot(
            score = 120, streakDays = 2,
            topGames = listOf(GameStat("gone", 90 * min, 3, 100), GameStat("here", 60 * min, 1, 95)),
            weeks = listOf(WeekTotal(98, 120 * min), WeekTotal(91, 240 * min), WeekTotal(84, 1 * min), WeekTotal(77, 0), WeekTotal(70, 0)),
        )
        val c = ActivityModel.build(snapshot, mapOf("here" to app("here")), emptyList(), todayEpochDay = 100, zone = ZoneOffset.UTC)
        assertEquals(listOf("here"), c.topGames.map { it.app.packageName })
        assertEquals("Last played 5 days ago", c.topGames[0].lastPlayed)
        val rows = c.playtime!!.rows
        assertEquals(1f, rows[0].fraction, 0f)
        assertEquals(true, rows[1].fraction > 0f)
        assertEquals(0f, rows[2].fraction, 0f)
        // No screenshots: the layout ends after Playtime and has no screenshot column.
        val layout = ActivityModel.layout(c)
        assertNull(layout.screenshotsX)
        assertEquals(1116f + 606f, layout.width.value, 0f)

        val empty = ActivityModel.build(null, emptyMap(), emptyList(), 100, ZoneOffset.UTC)
        assertNull(empty.playtime)
        assertNull(empty.profile)
        assertEquals(426f, ActivityModel.layout(empty).width.value, 0f)
    }
}
