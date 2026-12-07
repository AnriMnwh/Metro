package app.metro.launcher.data.roms

import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import app.metro.launcher.core.Definitions
import app.metro.launcher.core.SwitchFileKind
import app.metro.launcher.core.SystemDef
import app.metro.launcher.core.classifySwitchTitle
import app.metro.launcher.core.cleanTitle
import app.metro.launcher.core.hasControlOrTab
import app.metro.launcher.core.matchSystem
import app.metro.launcher.core.psvitaTitleId
import app.metro.launcher.core.romKey
import app.metro.launcher.core.sanitizePersistedField
import app.metro.launcher.core.sfoTitle
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class ScanBudgetExceededException(message: String) : IOException(message)

/**
 * Reads a granted SAF tree with [DocumentsContract] child queries: the systems directly below the root, files up to
 * three levels below a system folder, `X.<ext>/X.<ext>` folders, `.psvita` files and an `ux0/app/<ID>` Vita install
 * within two levels of the root. Never caches; every call queries again.
 */
class SafRomScanner(private val resolver: ContentResolver) {
    data class Doc(val id: String, val name: String, val isDir: Boolean, val sizeBytes: Long, val modified: Long)

    sealed interface ReadResult {
        data class Ok(val text: String) : ReadResult
        data object TooLarge : ReadResult
        data object Error : ReadResult
    }

    private class ScanBudget(private val startMs: Long = SystemClock.elapsedRealtime()) {
        var queries = 0
        var games = 0

        fun checkQuery() {
            if (++queries > MAX_QUERIES) throw ScanBudgetExceededException("query budget exceeded")
            checkTime()
        }

        fun checkGame() {
            if (++games > MAX_TOTAL_GAMES) throw ScanBudgetExceededException("game count budget exceeded")
        }

        fun checkTime() {
            if (SystemClock.elapsedRealtime() - startMs > MAX_SCAN_MS) {
                throw ScanBudgetExceededException("scan wall-clock budget exceeded")
            }
        }
    }

    /** The children of [parentId] in [treeUri]; throws when the grant is gone or cursor is null. */
    fun children(treeUri: Uri, parentId: String): List<Doc> = children(treeUri, parentId, null)

    private fun children(treeUri: Uri, parentId: String, budget: ScanBudget?): List<Doc> {
        budget?.checkQuery()
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val out = ArrayList<Doc>()
        val cursor = resolver.query(
            query,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            ),
            null,
            null,
            null,
        ) ?: throw IOException("null cursor for $parentId")
        cursor.use { c ->
            var rows = 0
            while (c.moveToNext()) {
                if (++rows > MAX_ROWS_PER_DIR) throw ScanBudgetExceededException("directory row budget exceeded")
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                out += Doc(id, name, isDir, if (c.isNull(3)) 0L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4))
            }
        }
        return out
    }

    /** [limit] bytes of the document as UTF-8, or null when it cannot be opened. */
    fun readText(treeUri: Uri, documentId: String, limit: Int): String? =
        (readTextStrict(treeUri, documentId, limit) as? ReadResult.Ok)?.text

    /** Reads at most [limit] bytes as UTF-8, distinguishing [ReadResult.TooLarge] from [ReadResult.Error]. */
    fun readTextStrict(treeUri: Uri, documentId: String, limit: Int): ReadResult = try {
        open(treeUri, documentId)?.use { input ->
            val out = ByteArrayOutputStream(minOf(limit, 4096))
            val buf = ByteArray(1024)
            var total = 0
            while (total <= limit) {
                val n = input.read(buf, 0, minOf(buf.size, limit + 1 - total))
                if (n <= 0) break
                total += n
                if (total > limit) return ReadResult.TooLarge
                out.write(buf, 0, n)
            }
            ReadResult.Ok(out.toString(Charsets.UTF_8.name()))
        } ?: ReadResult.Error
    } catch (_: Exception) {
        ReadResult.Error
    }

    /** The bytes of the document, or null; SFO headers and Vita files are a few hundred bytes. */
    fun readBytes(treeUri: Uri, documentId: String, limit: Int): ByteArray? = try {
        open(treeUri, documentId)?.use { input ->
            val out = ByteArrayOutputStream(limit)
            val buf = ByteArray(4096)
            var total = 0
            while (total < limit) {
                val n = input.read(buf, 0, minOf(buf.size, limit - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toByteArray()
        }
    } catch (_: Exception) {
        null
    }

    /** Every game below [treeUri]. Throws when the root cannot be listed or a scan budget is exceeded. */
    fun scanRoot(treeUri: Uri, defs: Definitions): List<RomRecord> {
        val budget = ScanBudget()
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val top = children(treeUri, rootId, budget)
        val out = ArrayList<RomRecord>()
        val seen = HashSet<String>()
        for (doc in top) {
            if (!doc.isDir || doc.name.startsWith(".")) continue
            val system = matchSystem(doc.name, defs.systems) ?: continue
            scanSystem(treeUri, system, doc, emptyList(), 0, out, seen, budget)
        }
        scanVitaStorage(treeUri, rootId, top, defs, out, seen, budget)
        return out
    }

    private fun scanSystem(
        treeUri: Uri,
        system: SystemDef,
        folder: Doc,
        prefix: List<String>,
        depth: Int,
        out: MutableList<RomRecord>,
        seen: MutableSet<String>,
        budget: ScanBudget,
        prelisted: List<Doc>? = null,
        inheritedHidden: Set<String> = emptySet(),
    ) {
        val docs = prelisted ?: children(treeUri, folder.id, budget)
        val localHidden = RomScanRules.hiddenCompanionNames(docs, system) { readText(treeUri, it.id, COMPANION_LIMIT) }
        val prefixStr = if (prefix.isEmpty()) "" else prefix.joinToString("/") + "/"
        val allHidden = if (localHidden.isEmpty()) {
            inheritedHidden
        } else {
            inheritedHidden + localHidden.map { rel ->
                (prefixStr + rel.removePrefix("./")).lowercase()
            }
        }
        for (doc in docs) {
            val name = doc.name
            if (name.startsWith(".")) continue
            if (system.ignore?.containsMatchIn(name) == true) continue
            if (doc.isDir) {
                if (system.id == PS3_ID && RomScanRules.isPs3DirGame(name)) {
                    add(out, seen, treeUri, system, doc, (prefix + name).joinToString("/"), cleanTitle(name), null, budget)
                    continue
                }
                if (system.id == SWITCH_ID) {
                    val subDocs = children(treeUri, doc.id, budget)
                    val picked = RomScanRules.pickSwitchFolderGame(doc, subDocs, system, prefix)
                    if (picked != null) {
                        add(out, seen, treeUri, system, picked.doc, picked.relativePath, picked.title, null, budget)
                        continue
                    }
                    if (subDocs.any { !it.isDir && extension(it.name) in system.extensions }) continue
                    if (depth < MAX_DEPTH) scanSystem(treeUri, system, doc, prefix + name, depth + 1, out, seen, budget, subDocs, allHidden)
                    continue
                }
                if (system.id == DREAMCAST_ID) {
                    val subDocs = children(treeUri, doc.id, budget)
                    val picked = RomScanRules.pickDreamcastFolderGame(doc, subDocs, prefix)
                    if (picked != null) {
                        add(out, seen, treeUri, system, picked.doc, picked.relativePath, picked.title, null, budget)
                        continue
                    }
                    if (depth < MAX_DEPTH) scanSystem(treeUri, system, doc, prefix + name, depth + 1, out, seen, budget, subDocs, allHidden)
                    continue
                }
                if (isFolderGame(treeUri, system, doc, budget)) {
                    add(out, seen, treeUri, system, doc, (prefix + name).joinToString("/"), cleanTitle(name), null, budget)
                    continue
                }
                if (depth < MAX_DEPTH) scanSystem(treeUri, system, doc, prefix + name, depth + 1, out, seen, budget, inheritedHidden = allHidden)
                continue
            }
            val relLower = (prefixStr + name).lowercase()
            if (name.lowercase() in localHidden || relLower in allHidden) continue
            val ext = extension(name)
            if (ext == null || ext !in system.extensions) continue
            if (system.id == SWITCH_ID && classifySwitchTitle(name) != SwitchFileKind.BASE) continue
            if (ext == PSPVITA) {
                val id = vitaId(treeUri, doc) ?: continue
                add(out, seen, treeUri, system, doc, id, cleanTitle(name), id, budget)
            } else {
                add(out, seen, treeUri, system, doc, (prefix + name).joinToString("/"), cleanTitle(name), null, budget)
            }
        }
    }

    /** A directory named `X.<ext>` that contains `X.<ext>` is one game (installed Switch and 3DS dumps look like this). */
    private fun isFolderGame(treeUri: Uri, system: SystemDef, doc: Doc, budget: ScanBudget): Boolean {
        val ext = extension(doc.name) ?: return false
        if (ext !in system.extensions) return false
        return children(treeUri, doc.id, budget).any { !it.isDir && it.name.equals(doc.name, ignoreCase = true) }
    }

    private fun scanVitaStorage(
        treeUri: Uri,
        rootId: String,
        top: List<Doc>,
        defs: Definitions,
        out: MutableList<RomRecord>,
        seen: MutableSet<String>,
        budget: ScanBudget,
    ) {
        val system = defs.systems.firstOrNull { it.id == PSPVITA_ID } ?: return
        val ux0 = findUx0(treeUri, rootId, top, budget) ?: return
        val app = children(treeUri, ux0, budget).firstOrNull { it.isDir && it.name == "app" } ?: return
        for (doc in children(treeUri, app.id, budget)) {
            if (!doc.isDir || !TITLE_ID.matches(doc.name)) continue
            val title = sceSysTitle(treeUri, doc, budget) ?: doc.name
            add(out, seen, treeUri, system, doc, doc.name, title, doc.name, budget)
        }
    }

    /** The `ux0` folder of a Vita3K storage directory: the root itself, or one level below a Vita folder. */
    private fun findUx0(treeUri: Uri, rootId: String, top: List<Doc>, budget: ScanBudget): String? {
        if (top.any { it.isDir && it.name == "app" }) return rootId
        for (doc in top) {
            if (!doc.isDir) continue
            if (doc.name == "ux0") return doc.id
            if (doc.name.lowercase() in VITA_PARENT_FOLDERS) {
                for (child in children(treeUri, doc.id, budget)) {
                    if (child.isDir && child.name == "ux0") return child.id
                }
            }
        }
        return null
    }

    private fun sceSysTitle(treeUri: Uri, title: Doc, budget: ScanBudget): String? {
        val sceSys = children(treeUri, title.id, budget).firstOrNull { it.isDir && it.name == "sce_sys" } ?: return null
        val sfo = children(treeUri, sceSys.id, budget).firstOrNull { !it.isDir && it.name == "param.sfo" } ?: return null
        return readBytes(treeUri, sfo.id, SFO_LIMIT)?.let(::sfoTitle)
    }

    private fun vitaId(treeUri: Uri, doc: Doc): String? =
        readText(treeUri, doc.id, PSVITA_LIMIT)?.let(::psvitaTitleId)

    private fun add(
        out: MutableList<RomRecord>,
        seen: MutableSet<String>,
        treeUri: Uri,
        system: SystemDef,
        doc: Doc,
        relativePath: String,
        title: String,
        titleId: String?,
        budget: ScanBudget,
    ) {
        val treeStr = treeUri.toString()
        if (hasControlOrTab(treeStr) || hasControlOrTab(doc.id) || hasControlOrTab(doc.name)) return
        if (titleId != null && hasControlOrTab(titleId)) return
        val key = romKey(system.id, relativePath) ?: return
        if (!seen.add(key.value)) return
        budget.checkGame()
        val safeTitle = sanitizePersistedField(title, 128).ifEmpty { sanitizePersistedField(doc.name, 128) }
        out += RomRecord(
            system = system.id,
            relativePath = relativePath,
            sizeBytes = doc.sizeBytes,
            lastModified = doc.modified,
            treeUri = treeStr,
            documentId = doc.id,
            displayName = doc.name,
            title = safeTitle.ifEmpty { doc.name },
            titleId = titleId,
        )
    }

    private fun open(treeUri: Uri, documentId: String): InputStream? =
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId))

    companion object {
        /** Below the system folder: one level of game files and three levels of subfolders. */
        const val MAX_DEPTH = 3
        private const val MAX_QUERIES = 500
        private const val MAX_ROWS_PER_DIR = 2_000
        private const val MAX_TOTAL_GAMES = 5_000
        private const val MAX_SCAN_MS = 30_000L
        private const val PSPVITA = ".psvita"
        private const val PSPVITA_ID = "psvita"
        private const val SWITCH_ID = "switch"
        private const val DREAMCAST_ID = "dreamcast"
        private const val PS3_ID = "ps3"
        private const val PSVITA_LIMIT = 1024
        private const val COMPANION_LIMIT = 64 * 1024
        private const val SFO_LIMIT = 64 * 1024
        private val TITLE_ID = Regex("[A-Z]{4}\\d{5}")
        private val VITA_PARENT_FOLDERS = setOf("vita3k", "psvita", "vita")

        fun extension(name: String): String? {
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot == name.length - 1) return null
            return name.substring(dot).lowercase()
        }
    }
}
