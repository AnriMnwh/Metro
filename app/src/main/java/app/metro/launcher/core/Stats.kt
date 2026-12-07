package app.metro.launcher.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class UsageKind { RESUMED, PAUSED, SCREEN_OFF, SHUTDOWN }

data class UsageEvt(val atMs: Long, val id: String, val kind: UsageKind)

/** Play time of one app (package in 2a; 2d adds ROM ids) on one local day. */
data class DayPlay(val epochDay: Long, val id: String, val ms: Long)

/** A session still running at the end of an ingest; its time up to [sinceMs] has already been credited. */
data class OpenSession(val id: String, val sinceMs: Long)

data class FoldResult(val days: List<DayPlay>, val open: OpenSession?)

/**
 * Turns chronological usage events into per-day play time. A session opens on RESUMED and closes on the same id's
 * PAUSED, on another id's RESUMED, on SCREEN_OFF or on SHUTDOWN; time is split at local midnight in [zone].
 *
 * A session still open at the end is credited up to [untilMs] and returned with `sinceMs = untilMs`, so the next
 * ingest (fed that [OpenSession] and the events after [untilMs]) continues it without counting anything twice.
 * Events after [untilMs] are ignored.
 */
fun foldSessions(events: List<UsageEvt>, open: OpenSession?, untilMs: Long, zone: ZoneId): FoldResult {
    val totals = LinkedHashMap<Pair<Long, String>, Long>()
    fun credit(id: String, from: Long, to: Long) {
        var start = from
        while (start < to) {
            val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
            val nextMidnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(to, nextMidnight)
            totals.merge(day.toEpochDay() to id, end - start, Long::plus)
            start = end
        }
    }

    var current = open
    for (e in events) {
        if (e.atMs > untilMs) break
        val cur = current
        when (e.kind) {
            UsageKind.RESUMED -> if (cur == null || cur.id != e.id) {
                if (cur != null) credit(cur.id, cur.sinceMs, e.atMs)
                current = OpenSession(e.id, e.atMs)
            }
            UsageKind.PAUSED -> if (cur != null && cur.id == e.id) {
                credit(cur.id, cur.sinceMs, e.atMs)
                current = null
            }
            UsageKind.SCREEN_OFF, UsageKind.SHUTDOWN -> if (cur != null) {
                credit(cur.id, cur.sinceMs, e.atMs)
                current = null
            }
        }
    }
    val last = current
    if (last != null && last.sinceMs < untilMs) {
        credit(last.id, last.sinceMs, untilMs)
        current = OpenSession(last.id, untilMs)
    }
    val days = totals.mapNotNull { (k, ms) -> if (ms > 0) DayPlay(k.first, k.second, ms) else null }
    return FoldResult(days, current)
}

data class GameStat(val id: String, val totalMs: Long, val daysPlayed: Int, val lastEpochDay: Long)

data class WeekTotal(val startEpochDay: Long, val ms: Long)

/**
 * [streakDays] is the score term: play days whose previous day was also a play day.
 * [topGames]: the last 30 days (today included), most played first, at most [TOP_GAMES].
 * [weeks]: this week first, then the [WEEKS] − 1 before it; zero weeks included.
 * [totals]: every played game, all time (no window), by id.
 */
data class StatsSnapshot(
    val score: Int,
    val streakDays: Int,
    val topGames: List<GameStat>,
    val weeks: List<WeekTotal>,
    val totals: Map<String, GameStat> = emptyMap(),
)

const val TOP_GAMES = 4
const val WEEKS = 5
const val TOP_WINDOW_DAYS = 30

/** A game counts as tried, and a day as a play day, from this much game time. */
const val MEANINGFUL_PLAY_MS = 10L * 60 * 1000

private const val SCORE_UNIT_MS = 360_000L

/**
 * Score = 10 × ⌊game ms ÷ 360,000⌋ + 250 × games tried + 50 × streak days, over every row whose id is in [games].
 */
fun snapshot(days: List<DayPlay>, games: Set<String>, todayEpochDay: Long, firstDay: DayOfWeek): StatsSnapshot {
    val played = days.filter { it.id in games && it.ms > 0 }

    val totalMs = played.sumOf { it.ms }
    val tried = played.groupingBy { it.id }.fold(0L) { acc, d -> acc + d.ms }.count { it.value >= MEANINGFUL_PLAY_MS }
    val playDays = played.groupingBy { it.epochDay }.fold(0L) { acc, d -> acc + d.ms }
        .filterValues { it >= MEANINGFUL_PLAY_MS }.keys
    val streakDays = playDays.count { (it - 1) in playDays }
    val score = 10 * (totalMs / SCORE_UNIT_MS).toInt() + 250 * tried + 50 * streakDays

    val windowStart = todayEpochDay - (TOP_WINDOW_DAYS - 1)
    val topGames = played.filter { it.epochDay in windowStart..todayEpochDay }
        .groupBy { it.id }
        .map { (id, rows) ->
            GameStat(id, rows.sumOf { it.ms }, rows.map { it.epochDay }.distinct().size, rows.maxOf { it.epochDay })
        }
        .sortedWith(compareByDescending<GameStat> { it.totalMs }.thenBy { it.id })
        .take(TOP_GAMES)

    val back = Math.floorMod(LocalDate.ofEpochDay(todayEpochDay).dayOfWeek.value - firstDay.value, 7)
    val thisWeek = todayEpochDay - back
    val weeks = (0 until WEEKS).map { i ->
        val start = thisWeek - 7L * i
        WeekTotal(start, played.filter { it.epochDay in start until start + 7 }.sumOf { it.ms })
    }
    val totals = played.groupBy { it.id }
        .map { (id, rows) ->
            GameStat(id, rows.sumOf { it.ms }, rows.map { it.epochDay }.distinct().size, rows.maxOf { it.epochDay })
        }
        .sortedWith(compareByDescending<GameStat> { it.totalMs }.thenBy { it.id })
        .associateByTo(LinkedHashMap()) { it.id }
    return StatsSnapshot(score, streakDays, topGames, weeks, totals)
}

const val ROM_IDLE_MS = 30_000L

/** A launched ROM still in play: [packageName] is its emulator, [idleSinceMs] the idle clock's start, if running. */
data class RomRun(val packageName: String, val romId: String, val idleSinceMs: Long?)

data class Attributed(val events: List<UsageEvt>, val run: RomRun?)

private data class TimedAttr(val atMs: Long, val rec: RomLogRecord?, val evt: UsageEvt?)

/**
 * Relabels the emulator's usage events to the ROM it runs, before [foldSessions].
 *
 * A Launch starts a run with the idle clock at launch time. The emulator's RESUMED within [ROM_IDLE_MS] of the clock
 * start continues the run (clock off). Another id's RESUMED starts the clock if it is off; SCREEN_OFF stops it. End,
 * SHUTDOWN or a clock past [ROM_IDLE_MS] ends the run. A log record sorts before an event at the same ms.
 *
 * The returned [Attributed.run] carries the run (with its clock) into the next ingest; null when none is open.
 */
fun attributeRoms(events: List<UsageEvt>, log: List<RomLogRecord>, run: RomRun?): Attributed {
    if (log.isEmpty() && run == null) return Attributed(events, null)

    val timeline = ArrayList<TimedAttr>(events.size + log.size)
    log.mapTo(timeline) { TimedAttr(it.atMs, it, null) }
    events.mapTo(timeline) { TimedAttr(it.atMs, null, it) }
    timeline.sortWith(compareBy<TimedAttr> { it.atMs }.thenBy { if (it.rec != null) 0 else 1 })

    var cur = run
    val out = ArrayList<UsageEvt>(events.size)
    for (item in timeline) {
        val rec = item.rec
        if (rec != null) {
            when (rec) {
                is RomLogRecord.Launch -> cur = RomRun(rec.packageName, rec.romId, rec.atMs)
                is RomLogRecord.End -> if (cur?.packageName == rec.packageName) cur = null
            }
            continue
        }
        val e = item.evt ?: continue
        val clock = cur?.idleSinceMs
        if (clock != null && item.atMs - clock > ROM_IDLE_MS) cur = null

        val c = cur
        if (c == null) {
            out += e
            continue
        }
        when (e.kind) {
            UsageKind.RESUMED -> if (e.id == c.packageName) {
                out += e.copy(id = c.romId)
                if (c.idleSinceMs != null) cur = c.copy(idleSinceMs = null)
            } else {
                out += e
                if (c.idleSinceMs == null) cur = c.copy(idleSinceMs = e.atMs)
            }
            UsageKind.PAUSED -> out += if (e.id == c.packageName) e.copy(id = c.romId) else e
            UsageKind.SCREEN_OFF -> {
                out += e
                // If the user had already left the emulator (idleSinceMs != null), keep the idle clock running so
                // sleeping on Home never extends the 30s grace window. If they were still playing (idleSinceMs == null),
                // keep the run open so waking back into the emulator continues it.
            }
            UsageKind.SHUTDOWN -> {
                out += e
                cur = null
            }
        }
    }
    return Attributed(out, cur)
}
