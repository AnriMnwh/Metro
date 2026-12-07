package app.metro.launcher.data

import app.metro.launcher.core.DayPlay
import app.metro.launcher.core.OpenSession
import app.metro.launcher.core.RomRun
import app.metro.launcher.data.usage.StatsData
import app.metro.launcher.data.usage.StatsFile
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatsFileTest {
    /** Under the module's build dir (the test working dir), never the system temp folder. */
    private val root = File("build/tmp/StatsFileTest").apply { deleteRecursively() }

    @After fun cleanUp() {
        root.deleteRecursively()
    }

    private val data = StatsData(
        ingestedMs = 1_764_590_400_000L,
        open = OpenSession("org.dolphinemu.dolphinemu", 1_764_590_000_000L),
        games = setOf("org.dolphinemu.dolphinemu", "com.example.gone"),
        days = listOf(DayPlay(20_400, "org.dolphinemu.dolphinemu", 3_600_000), DayPlay(20_401, "com.example.gone", 90_000)),
        run = RomRun("org.dolphinemu.dolphinemu", "rom:gc/Mario.iso", 1_764_589_999_000L),
    )

    /** Bug: one corrupt line (a torn write, a hand edit) makes the whole file unreadable and the history is lost. */
    @Test fun corruptLinesAreSkippedAndTheRestSurvives() {
        val text = StatsFile.format(data)
            .replace("d\t20401\t", "d\t2x401\t") // damaged day number
            .plus("d\t20402\tcom.example.half\n".substring(0, 12)) // truncated last line
            .plus("\u0000garbage\n")
        val parsed = StatsFile.parse(text)
        assertEquals(listOf(DayPlay(20_400, "org.dolphinemu.dolphinemu", 3_600_000)), parsed.days)
        assertEquals(data.ingestedMs, parsed.ingestedMs)
        assertEquals(data.open, parsed.open)
        assertEquals(data.games, parsed.games)
        assertEquals(data.run, parsed.run)
    }

    /** Bug: an open ROM run is lost on round-trip, so the emulator is credited instead of the ROM after a refresh. */
    @Test fun romRunRoundTripsWithAndWithoutIdleClock() {
        val noClock = data.copy(run = RomRun("org.dolphinemu.dolphinemu", "rom:gc/Mario.iso", null))
        assertEquals(noClock.run, StatsFile.parse(StatsFile.format(noClock)).run)
        assertEquals(data.run, StatsFile.parse(StatsFile.format(data)).run)
        assertNull(StatsFile.parse(StatsFile.format(data.copy(run = null))).run)
        // A damaged record is skipped instead of inventing a run.
        val damaged = StatsFile.format(noClock) + "r\torg.dolphinemu.dolphinemu\t\t-\n"
        assertEquals(noClock.run, StatsFile.parse(damaged).run)
    }

    /** Bug: the ingest mark or the open session is lost on rewrite, so the next ingest re-counts or drops time. */
    @Test fun writeThenReadRoundTripsEverything() {
        val file = File(root, "stats/days.tsv")
        StatsFile.write(file, data)
        val back = StatsFile.read(file)!!
        assertEquals(data, back.copy(days = back.days.sortedBy { it.epochDay }))
        assertEquals(listOf("days.tsv"), file.parentFile!!.list()!!.toList()) // no temp file left behind
    }
}
