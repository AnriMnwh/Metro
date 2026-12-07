package app.metro.launcher.ui.dashboard.panes

import androidx.compose.ui.unit.Dp
import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.Capture
import app.metro.launcher.core.StatsSnapshot
import app.metro.launcher.ui.theme.Metro
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** One "Top games" row: the installed app and its two sub-lines. */
data class TopGameRow(val app: AppEntry, val played: String, val lastPlayed: String)

/** One earlier-week row of the Playtime section; [fraction] is the bar length against the busiest of the five weeks. */
data class WeekRow(val label: String, val duration: String, val fraction: Float)

data class PlaytimeContent(val total: String, val change: String, val rows: List<WeekRow>)

/** What the profile tile says about play stats. Both null when stats are off or still loading. */
data class ProfileStats(val score: String, val streak: String)

/** A recent screenshot with its age line. */
data class ShotTile(val capture: Capture, val age: String)

/** Everything the Activity pane shows, as display strings. Empty sections are null or empty and collapse. */
data class ActivityContent(
    val profile: ProfileStats?,
    val topGames: List<TopGameRow>,
    val playtime: PlaytimeContent?,
    val screenshots: List<ShotTile>,
)

/**
 * Pane-local x of each present section and the pane's content width. Sections collapse in order; a list column (Top
 * games, Playtime) is [Metro.Dimens.ListGap] from its neighbours, other sections [Metro.Dimens.SectionGap].
 */
data class ActivityLayout(val topGamesX: Dp?, val playtimeX: Dp?, val screenshotsX: Dp?, val width: Dp)

object ActivityModel {
    fun build(
        snapshot: StatsSnapshot?,
        installed: Map<String, AppEntry>,
        captures: List<Capture>,
        todayEpochDay: Long,
        zone: ZoneId,
    ): ActivityContent {
        val topGames = snapshot?.topGames.orEmpty().mapNotNull { stat ->
            val app = installed[stat.id] ?: return@mapNotNull null
            TopGameRow(app, playedDays(stat.daysPlayed), "Last played ${ago(todayEpochDay - stat.lastEpochDay)}")
        }
        val weeks = snapshot?.weeks.orEmpty()
        val playtime = if (weeks.any { it.ms > 0 }) {
            val busiest = weeks.maxOf { it.ms }
            PlaytimeContent(
                total = duration(weeks[0].ms),
                change = weekChange(weeks[0].ms, weeks.getOrNull(1)?.ms ?: 0L),
                rows = weeks.drop(1).mapIndexed { i, w ->
                    val fraction = if (w.ms <= 0) 0f else (w.ms.toFloat() / busiest).coerceIn(MIN_BAR, 1f)
                    WeekRow(weekLabel(i + 1), duration(w.ms), fraction)
                },
            )
        } else {
            null
        }
        val shots = captures.take(MAX_SHOTS).map { ShotTile(it, ago(todayEpochDay - epochDay(it.takenMs, zone)).replaceFirstChar(Char::uppercase)) }
        return ActivityContent(
            profile = snapshot?.let { ProfileStats("◆ ${it.score}", streakDays(it.streakDays)) },
            topGames = topGames,
            playtime = playtime,
            screenshots = shots,
        )
    }

    /**
     * [askScreenshots]: the captures feature is on but media access is missing, so the Screenshots section holds one
     * [Metro.Dimens.MediaSmallWidth]-wide "Allow screenshots" tile instead of the captures.
     */
    fun layout(content: ActivityContent, askScreenshots: Boolean = false): ActivityLayout {
        val d = Metro.Dimens
        var x = d.ActivityProfileWidth
        var afterList = false
        fun place(width: Dp, present: Boolean, list: Boolean): Dp? {
            if (!present) return null
            val at = x + if (list || afterList) d.ListGap else d.SectionGap
            x = at + width
            afterList = list
            return at
        }
        val games = place(d.ActivityTopGamesWidth, content.topGames.isNotEmpty(), list = true)
        val time = place(d.ActivityPlaytimeWidth, content.playtime != null, list = true)
        val shots = when {
            askScreenshots -> place(d.MediaSmallWidth, true, list = false)
            else -> place(d.LargeMediaWidth, content.screenshots.isNotEmpty(), list = false)
        }
        return ActivityLayout(games, time, shots, x)
    }

    fun playedDays(days: Int): String = "Played ${plural(days, "day")}"

    fun streakDays(days: Int): String = if (days <= 0) "No streak yet" else plural(days, "streak day")

    /** [daysBack] whole days before today: "today", "yesterday", "3 days ago", "2 weeks ago", "1 month ago". */
    fun ago(daysBack: Long): String = when {
        daysBack <= 0 -> "today"
        daysBack == 1L -> "yesterday"
        daysBack < 7 -> "$daysBack days ago"
        daysBack < 30 -> "${plural(daysBack / 7, "week")} ago"
        else -> "${plural(daysBack / 30, "month")} ago"
    }

    /** Whole minutes only: "12h 40m", "3h", "40m", "0m". */
    fun duration(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0) / 60_000).toInt()
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    fun weekChange(thisWeekMs: Long, lastWeekMs: Long): String {
        val delta = thisWeekMs - lastWeekMs
        // Compare on the displayed minute so "+0m" never shows.
        val shown = duration(abs(delta))
        return when {
            shown == "0m" -> "Same as last week"
            delta > 0 -> "+$shown from last week"
            else -> "\u2212$shown from last week"
        }
    }

    /** Row label for the week [weeksBack] (≥ 1) before this one. */
    fun weekLabel(weeksBack: Int): String = if (weeksBack == 1) "Last week" else "$weeksBack weeks ago"

    fun epochDay(ms: Long, zone: ZoneId): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

    private fun plural(n: Number, noun: String) = "$n $noun${if (n.toLong() == 1L) "" else "s"}"

    /** Shortest bar drawn for a non-empty week, so a little play is still visible. */
    private const val MIN_BAR = 0.03f
    const val MAX_SHOTS = 3
}
