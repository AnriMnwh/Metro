package app.metro.launcher.data.roms

import app.metro.launcher.core.hasControlOrTab
import app.metro.launcher.core.romKey
import app.metro.launcher.core.sanitizePersistedField
import app.metro.launcher.data.AtomicFiles
import java.io.File

/**
 * One game the scanner found: [system] is the definition id, [relativePath] the path below the system folder (the title
 * id for Vita titles), [displayName] the file or folder name an emulator is handed, and [title] the label the launcher
 * shows. [treeUri] and [documentId] rebuild the document URI without touching SAF.
 */
data class RomRecord(
    val system: String,
    val relativePath: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val treeUri: String,
    val documentId: String,
    val displayName: String,
    val title: String,
    val titleId: String?,
)

/**
 * `filesDir/roms/index.tsv`, one scanned game per line, tab-separated:
 * `system`, `relativePath`, `size`, `lastModified`, `treeUri`, `documentId`, `displayName`, `title`, `titleId` (`-` when
 * absent). Unknown or damaged lines are skipped, so one bad line never costs the rest. Written to a temp file and moved
 * into place. A file name containing a tab is never recorded (its key would break the pin list), so the fields stay
 * unambiguous.
 */
object RomIndexFile {
    const val DIR = "roms"
    const val NAME = "index.tsv"
    private const val NONE = "-"
    private const val FIELDS = 9
    private const val MAX_FILE_BYTES = 4 * 1024 * 1024

    fun read(file: File): List<RomRecord>? {
        val text = AtomicFiles.readTextCapped(file, MAX_FILE_BYTES) ?: return null
        return parse(text)
    }

    fun write(file: File, records: List<RomRecord>) {
        AtomicFiles.writeAtomic(file, format(records))
    }

    fun parse(text: String): List<RomRecord> {
        val out = ArrayList<RomRecord>()
        for (line in text.lineSequence()) {
            val f = line.split('\t')
            if (f.size != FIELDS) continue
            if (f[0].isEmpty() || f[1].isEmpty() || f[4].isEmpty() || f[5].isEmpty() || f[6].isEmpty()) continue
            if (romKey(f[0], f[1]) == null) continue
            if (hasControlOrTab(f[4]) || hasControlOrTab(f[5]) || hasControlOrTab(f[6])) continue
            val titleId = f[8].takeIf { it != NONE && it.isNotEmpty() && !hasControlOrTab(it) }
            val size = f[2].toLongOrNull() ?: 0L
            val modified = f[3].toLongOrNull() ?: 0L
            val safeTitle = sanitizePersistedField(f[7], 128).ifEmpty { sanitizePersistedField(f[6], 128) }
            out += RomRecord(
                system = f[0],
                relativePath = f[1],
                sizeBytes = size,
                lastModified = modified,
                treeUri = f[4],
                documentId = f[5],
                displayName = f[6],
                title = safeTitle.ifEmpty { f[6] },
                titleId = titleId,
            )
        }
        return out
    }

    fun format(records: List<RomRecord>): String = buildString {
        for (r in records.sortedWith(compareBy({ it.system }, { it.relativePath }))) {
            if (romKey(r.system, r.relativePath) == null) continue
            if (hasControlOrTab(r.treeUri) || hasControlOrTab(r.documentId) || hasControlOrTab(r.displayName)) continue
            val titleId = r.titleId?.takeIf { !hasControlOrTab(it) } ?: NONE
            val safeTitle = sanitizePersistedField(r.title, 128).ifEmpty { sanitizePersistedField(r.displayName, 128) }
            append(r.system).append('\t')
            append(r.relativePath).append('\t')
            append(r.sizeBytes).append('\t')
            append(r.lastModified).append('\t')
            append(r.treeUri).append('\t')
            append(r.documentId).append('\t')
            append(r.displayName).append('\t')
            append(safeTitle).append('\t')
            append(titleId).append('\n')
        }
    }
}
