package app.metro.launcher.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val min = 60_000L

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun epochDay(day: Int) = LocalDate.of(2026, 12, day).toEpochDay()

    private fun total(days: List<DayPlay>, id: String) = days.filter { it.id == id }.sumOf { it.ms }

    /** Bug: a session across midnight lands entirely on the day it started. */
    @Test fun sessionAcrossMidnightIsSplitBetweenTheTwoDays() {
        val events = listOf(UsageEvt(at(1, 23, 30), "g", UsageKind.RESUMED), UsageEvt(at(2, 0, 45), "g", UsageKind.PAUSED))
        val r = foldSessions(events, null, at(2, 3), zone)
        assertEquals(
            setOf(DayPlay(epochDay(1), "g", 30 * min), DayPlay(epochDay(2), "g", 45 * min)),
            r.days.toSet(),
        )
        assertNull(r.open)
    }

    /** Bug: the open session is credited up to the ingest end and then again from its start by the next ingest. */
    @Test fun openSessionContinuesIntoTheNextIngestWithoutDoubleCounting() {
        val first = foldSessions(listOf(UsageEvt(at(3, 10), "g", UsageKind.RESUMED)), null, at(3, 10, 20), zone)
        assertEquals(OpenSession("g", at(3, 10, 20)), first.open)

        val second = foldSessions(listOf(UsageEvt(at(3, 10, 50), "g", UsageKind.PAUSED)), first.open, at(3, 11), zone)
        assertEquals(50 * min, total(first.days + second.days, "g"))
        assertNull(second.open)
    }

    /** Bug: screen-off does not end the session, so a game left open overnight earns hours of play. */
    @Test fun screenOffEndsTheSessionAndOnlyAResumeRestartsIt() {
        val events = listOf(
            UsageEvt(at(4, 20), "g", UsageKind.RESUMED),
            UsageEvt(at(4, 20, 15), "", UsageKind.SCREEN_OFF),
            // The pause the game logs when the screen comes back much later must not close a phantom session.
            UsageEvt(at(5, 7), "g", UsageKind.PAUSED),
        )
        val r = foldSessions(events, null, at(5, 8), zone)
        assertEquals(15 * min, total(r.days, "g"))
        assertNull(r.open)
    }

    /** Bug: switching straight to another app (no PAUSED logged) keeps crediting the first one. */
    @Test fun resumeOfAnotherAppClosesTheCurrentSession() {
        val events = listOf(UsageEvt(at(6, 9), "a", UsageKind.RESUMED), UsageEvt(at(6, 9, 10), "b", UsageKind.RESUMED))
        val r = foldSessions(events, null, at(6, 9, 30), zone)
        assertEquals(10 * min, total(r.days, "a"))
        assertEquals(20 * min, total(r.days, "b"))
    }

    /** Bug: two play days separated by a gap still count as a streak. */
    @Test fun streakNeedsConsecutivePlayDays() {
        val today = epochDay(20)
        val days = listOf(
            DayPlay(today - 5, "g", 30 * min),
            DayPlay(today - 3, "g", 30 * min), // gap of one day: no streak
            DayPlay(today - 1, "g", 30 * min),
            DayPlay(today, "g", 30 * min), // consecutive: one streak day
        )
        val s = snapshot(days, setOf("g"), today, DayOfWeek.MONDAY)
        assertEquals(1, s.streakDays)
        // 120 min = 20 units of 6 min; one game tried; one streak day.
        assertEquals(10 * 20 + 250 * 1 + 50 * 1, s.score)
    }

    /** Bug: a two-minute game counts as tried, or a short day counts as a play day. */
    @Test fun briefPlayNeitherTriesAGameNorMakesAPlayDay() {
        val today = epochDay(20)
        val days = listOf(
            DayPlay(today - 1, "brief", 2 * min),
            DayPlay(today, "brief", 2 * min),
            DayPlay(today, "app", 120 * min), // not a game: never scores
        )
        val s = snapshot(days, setOf("brief"), today, DayOfWeek.MONDAY)
        assertEquals(0, s.streakDays)
        assertEquals(0, s.score) // 4 min is below one 6-min unit
    }

    /** Bug: Eden time goes to Eden instead of the ROM. */
    @Test fun emulatorSessionIsCreditedToTheRom() {
        val events = listOf(UsageEvt(at(7, 20), "eden", UsageKind.RESUMED), UsageEvt(at(7, 20, 30), "eden", UsageKind.PAUSED))
        val log = listOf(RomLogRecord.Launch(at(7, 20), "eden", "rom:switch/Mario.nsp", "Mario"))
        val a = attributeRoms(events, log, null)
        assertEquals(listOf("rom:switch/Mario.nsp", "rom:switch/Mario.nsp"), a.events.map { it.id })
        val r = foldSessions(a.events, null, at(7, 21), zone)
        assertEquals(30 * min, total(r.days, "rom:switch/Mario.nsp"))
        assertEquals(0L, total(r.days, "eden"))
    }

    /** Bug: sleeping mid-game moves the rest of the session to Eden. */
    @Test fun otherAppPausesTheClockAndAResumeWithinItKeepsTheRom() {
        val t = at(8, 20)
        val events = listOf(
            UsageEvt(t, "eden", UsageKind.RESUMED),
            UsageEvt(t + 60_000, "home", UsageKind.RESUMED), // game screen off or another app in front
            UsageEvt(t + 90_000, "eden", UsageKind.RESUMED), // back within ROM_IDLE_MS
            UsageEvt(t + 150_000, "eden", UsageKind.PAUSED),
        )
        val log = listOf(RomLogRecord.Launch(t, "eden", "rom:switch/Mario.nsp", "Mario"))
        val a = attributeRoms(events, log, null)
        assertEquals(listOf("rom:switch/Mario.nsp", "home", "rom:switch/Mario.nsp", "rom:switch/Mario.nsp"), a.events.map { it.id })
        assertEquals(RomRun("eden", "rom:switch/Mario.nsp", null), a.run)
        val r = foldSessions(a.events, null, at(8, 21), zone)
        assertEquals(60_000L + 60_000L, total(r.days, "rom:switch/Mario.nsp"))
        assertEquals(0L, total(r.days, "eden"))
    }

    /** Bug: Eden opened from its icon 10 min later is still credited to the ROM. */
    @Test fun emulatorOpenedLongAfterTheClockStartsIsNotTheRom() {
        val t = at(9, 20)
        val events = listOf(
            UsageEvt(t, "eden", UsageKind.RESUMED),
            UsageEvt(t + 11 * min, "home", UsageKind.RESUMED),
            UsageEvt(t + 12 * min, "eden", UsageKind.RESUMED), // past ROM_IDLE_MS: a plain Eden session
            UsageEvt(t + 13 * min, "eden", UsageKind.PAUSED),
        )
        val log = listOf(RomLogRecord.Launch(t, "eden", "rom:switch/Mario.nsp", "Mario"))
        val a = attributeRoms(events, log, null)
        assertEquals(listOf("rom:switch/Mario.nsp", "home", "eden", "eden"), a.events.map { it.id })
        assertNull(a.run)
        val r = foldSessions(a.events, null, at(9, 21), zone)
        assertEquals(11 * min, total(r.days, "rom:switch/Mario.nsp"))
        assertEquals(1 * min, total(r.days, "eden"))
    }

    /** Bug: a run is lost across an ingest, so the next refresh credits the emulator. */
    @Test fun runSurvivesAnIngest() {
        val t = at(10, 20)
        val first = attributeRoms(
            listOf(UsageEvt(t, "eden", UsageKind.RESUMED)),
            listOf(RomLogRecord.Launch(t, "eden", "rom:switch/Mario.nsp", "Mario")),
            null,
        )
        assertEquals(RomRun("eden", "rom:switch/Mario.nsp", null), first.run)

        val firstFold = foldSessions(first.events, null, t + 2 * min, zone)
        assertEquals(OpenSession("rom:switch/Mario.nsp", t + 2 * min), firstFold.open)

        val second = attributeRoms(listOf(UsageEvt(t + 5 * min, "eden", UsageKind.PAUSED)), emptyList(), first.run)
        assertEquals("rom:switch/Mario.nsp", second.events.single().id)
        val secondFold = foldSessions(second.events, firstFold.open, t + 6 * min, zone)
        assertNull(secondFold.open)
        assertEquals(5 * min, total(firstFold.days + secondFold.days, "rom:switch/Mario.nsp"))
        assertEquals(0L, total(firstFold.days + secondFold.days, "eden"))
    }

    @Test fun screenOffMidGameKeepsRunButScreenOffOnHomeDoesNotExtendIdleWindow() {
        val t = at(11, 0)
        val log = listOf(RomLogRecord.Launch(t, "eden", "rom:switch/Mario.nsp", "Mario"))
        val midGame = attributeRoms(
            listOf(
                UsageEvt(t, "eden", UsageKind.RESUMED),
                UsageEvt(t + 10_000, "eden", UsageKind.SCREEN_OFF),
                UsageEvt(t + 120_000, "eden", UsageKind.RESUMED),
                UsageEvt(t + 180_000, "eden", UsageKind.PAUSED),
            ),
            log,
            null,
        )
        assertEquals(listOf("rom:switch/Mario.nsp", "eden", "rom:switch/Mario.nsp", "rom:switch/Mario.nsp"), midGame.events.map { it.id })

        val onHomeSleep = attributeRoms(
            listOf(
                UsageEvt(t, "eden", UsageKind.RESUMED),
                UsageEvt(t + 10_000, "home", UsageKind.RESUMED),
                UsageEvt(t + 15_000, "home", UsageKind.SCREEN_OFF),
                UsageEvt(t + 120_000, "eden", UsageKind.RESUMED), // > 30s after Home: plain Eden
            ),
            log,
            null,
        )
        assertEquals("eden", onHomeSleep.events.last().id)
        assertNull(onHomeSleep.run)
    }

    /** Bug: `totals` is capped at 30 days. */
    @Test fun totalsCoverAllTime() {
        val today = epochDay(20)
        val days = listOf(
            DayPlay(today - 100, "g", 20 * min),
            DayPlay(today, "g", 10 * min),
            DayPlay(today, "other", 90 * min), // not a game
        )
        val s = snapshot(days, setOf("g"), today, DayOfWeek.MONDAY)
        assertEquals(30 * min, s.totals.getValue("g").totalMs)
        assertEquals(2, s.totals.getValue("g").daysPlayed)
        assertEquals(today, s.totals.getValue("g").lastEpochDay)
        assertTrue(s.topGames.none { it.totalMs == 30 * min })
    }
}
