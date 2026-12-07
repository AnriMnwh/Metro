package app.metro.launcher.data.usage

import app.metro.launcher.core.DayPlay
import app.metro.launcher.core.OpenSession
import app.metro.launcher.core.RomRun
import app.metro.launcher.core.hasControlOrTab
import app.metro.launcher.data.AtomicFiles
import java.io.File

/**
 * Everything play stats keep. [ingestedMs] is the end of the last folded event window; [games] are the ids last seen
 * as games, so an uninstalled game keeps scoring (only re-marking it as an app removes it). [run] is the ROM run still
 * open at [ingestedMs], carried into the next ingest.
 */
data class StatsData(
    val ingestedMs: Long,
    val open: OpenSession?,
    val games: Set<String>,
    val days: List<DayPlay>,
    val run: RomRun? = null,
)

/**
 * `stats/days.tsv`, one record per line, tab-separated:
 * `i <ingestedMs>`, `o <id> <sinceMs>`, `g <id>`, `d <epochDay> <id> <ms>`, `r <pkg> <romId> <idleSinceMs|->`.
 * Unknown or damaged lines are skipped, so one bad line never costs the rest. Written to a temp file and moved into
 * place.
 */
object StatsFile {
    const val DIR = "stats"
    const val NAME = "days.tsv"
    private const val MAX_FILE_BYTES = 2 * 1024 * 1024

    fun read(file: File): StatsData? {
        val text = AtomicFiles.readTextCapped(file, MAX_FILE_BYTES) ?: return null
        return parse(text)
    }

    fun write(file: File, data: StatsData) {
        AtomicFiles.writeAtomic(file, format(data))
    }

    fun parse(text: String): StatsData {
        var ingested = 0L
        var open: OpenSession? = null
        var run: RomRun? = null
        val games = HashSet<String>()
        val days = HashMap<Pair<Long, String>, Long>()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            when (f[0]) {
                "i" -> if (f.size == 2) f[1].toLongOrNull()?.let { ingested = it }
                "o" -> if (f.size == 3 && f[1].isNotEmpty() && !hasControlOrTab(f[1])) {
                    f[2].toLongOrNull()?.let { open = OpenSession(f[1], it) }
                }
                "g" -> if (f.size == 2 && f[1].isNotEmpty() && !hasControlOrTab(f[1])) games += f[1]
                "d" -> if (f.size == 4 && f[2].isNotEmpty() && !hasControlOrTab(f[2])) {
                    val day = f[1].toLongOrNull()
                    val ms = f[3].toLongOrNull()
                    if (day != null && ms != null && ms > 0) days.merge(day to f[2], ms, Long::plus)
                }
                "r" -> if (f.size == 4 && f[1].isNotEmpty() && f[2].isNotEmpty() &&
                    !hasControlOrTab(f[1]) && !hasControlOrTab(f[2])
                ) {
                    when (val idle = f[3]) {
                        "-" -> run = RomRun(f[1], f[2], null)
                        else -> idle.toLongOrNull()?.let { run = RomRun(f[1], f[2], it) }
                    }
                }
            }
        }
        return StatsData(ingested, open, games, days.map { (k, ms) -> DayPlay(k.first, k.second, ms) }, run)
    }

    fun format(data: StatsData): String = buildString {
        append("i\t").append(data.ingestedMs).append('\n')
        data.open?.takeIf { !hasControlOrTab(it.id) }?.let {
            append("o\t").append(it.id).append('\t').append(it.sinceMs).append('\n')
        }
        data.run?.takeIf { !hasControlOrTab(it.packageName) && !hasControlOrTab(it.romId) }?.let {
            append("r\t").append(it.packageName).append('\t').append(it.romId).append('\t')
            append(it.idleSinceMs?.toString() ?: "-").append('\n')
        }
        for (g in data.games.sorted()) {
            if (!hasControlOrTab(g)) append("g\t").append(g).append('\n')
        }
        for (d in data.days.sortedWith(compareBy<DayPlay> { it.epochDay }.thenBy { it.id })) {
            if (!hasControlOrTab(d.id)) {
                append("d\t").append(d.epochDay).append('\t').append(d.id).append('\t').append(d.ms).append('\n')
            }
        }
    }

    /** Sums [extra] into [base] per (day, id). */
    fun merge(base: List<DayPlay>, extra: List<DayPlay>): List<DayPlay> {
        if (extra.isEmpty()) return base
        val sum = LinkedHashMap<Pair<Long, String>, Long>()
        for (d in base) sum.merge(d.epochDay to d.id, d.ms, Long::plus)
        for (d in extra) sum.merge(d.epochDay to d.id, d.ms, Long::plus)
        return sum.map { (k, ms) -> DayPlay(k.first, k.second, ms) }
    }
}
