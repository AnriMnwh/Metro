package app.metro.launcher.data.roms

import app.metro.launcher.core.RomLogRecord
import app.metro.launcher.core.hasControlOrTab
import app.metro.launcher.core.sanitizePersistedField
import app.metro.launcher.data.AtomicFiles
import java.io.File

/**
 * `filesDir/roms/launch.tsv`, one ROM launch or run end per line, tab-separated:
 * `l <atMs> <package> <romId> <title>` for a launch, `e <atMs> <package>` for the end of a run. Kept for 14 days and
 * trimmed on every write (and capped at [MAX_RECORDS]). Unknown or damaged lines are skipped.
 */
object RomLaunchLogFile {
    const val DIR = "roms"
    const val NAME = "launch.tsv"
    const val KEEP_MS = 14L * 24 * 60 * 60 * 1000
    const val MAX_CLOCK_SKEW_MS = 5L * 60 * 1000
    const val MAX_RECORDS = 500
    private const val MAX_FILE_BYTES = 512 * 1024

    fun read(file: File): List<RomLogRecord> {
        val text = AtomicFiles.readTextCapped(file, MAX_FILE_BYTES) ?: return emptyList()
        return parse(text)
    }

    /** Appends [record], drops records older than 14 days or far in the future, and caps at [MAX_RECORDS]. */
    fun append(file: File, record: RomLogRecord, nowMs: Long) {
        val minMs = nowMs - KEEP_MS
        val maxMs = nowMs + MAX_CLOCK_SKEW_MS
        val kept = (read(file) + record)
            .filter { it.atMs in minMs..maxMs }
            .sortedBy { it.atMs }
            .takeLast(MAX_RECORDS)
        write(file, kept)
    }

    fun write(file: File, records: List<RomLogRecord>) {
        AtomicFiles.writeAtomic(file, format(records))
    }

    fun parse(text: String): List<RomLogRecord> {
        val out = ArrayList<RomLogRecord>()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            when {
                f.size == 5 && f[0] == "l" -> {
                    val at = f[1].toLongOrNull() ?: continue
                    if (f[2].isEmpty() || f[3].isEmpty() || hasControlOrTab(f[2]) || hasControlOrTab(f[3])) continue
                    out += RomLogRecord.Launch(at, f[2], f[3], sanitizePersistedField(f[4], 128))
                }
                f.size == 3 && f[0] == "e" -> {
                    val at = f[1].toLongOrNull() ?: continue
                    if (f[2].isEmpty() || hasControlOrTab(f[2])) continue
                    out += RomLogRecord.End(at, f[2])
                }
            }
        }
        return out
    }

    fun format(records: List<RomLogRecord>): String = buildString {
        for (r in records.sortedBy { it.atMs }) when (r) {
            is RomLogRecord.Launch -> {
                if (hasControlOrTab(r.packageName) || hasControlOrTab(r.romId)) continue
                append("l\t").append(r.atMs).append('\t').append(r.packageName).append('\t')
                    .append(r.romId).append('\t').append(sanitizePersistedField(r.title, 128)).append('\n')
            }
            is RomLogRecord.End -> {
                if (hasControlOrTab(r.packageName)) continue
                append("e\t").append(r.atMs).append('\t').append(r.packageName).append('\n')
            }
        }
    }
}
