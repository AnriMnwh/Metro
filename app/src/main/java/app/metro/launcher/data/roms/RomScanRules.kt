package app.metro.launcher.data.roms

import app.metro.launcher.core.SwitchFileKind
import app.metro.launcher.core.SystemDef
import app.metro.launcher.core.classifySwitchTitle
import app.metro.launcher.core.cleanTitle
import app.metro.launcher.core.parseCueEntries
import app.metro.launcher.core.parseGdiEntries
import app.metro.launcher.core.parseM3uEntries

internal data class ScannedItem(
    val doc: SafRomScanner.Doc,
    val relativePath: String,
    val title: String,
)

/**
 * Pure Amendment 5 scanning rules for Switch folder-as-game selection, multi-disc/companion hiding (`.m3u`, `.cue`,
 * `.gdi`), Dreamcast folder games, and `.ps3` directory games.
 */
internal object RomScanRules {
    /**
     * If [folder] under `switch` holds at least one BASE ROM, returns one [ScannedItem] titled from [folder]'s name
     * launching the largest BASE file (tie-broken by lowercase filename). Otherwise returns null.
     */
    fun pickSwitchFolderGame(
        folder: SafRomScanner.Doc,
        children: List<SafRomScanner.Doc>,
        system: SystemDef,
        prefix: List<String>,
    ): ScannedItem? {
        val bases = children.filter { doc ->
            !doc.isDir &&
                !doc.name.startsWith(".") &&
                system.ignore?.containsMatchIn(doc.name) != true &&
                SafRomScanner.extension(doc.name) in system.extensions &&
                classifySwitchTitle(doc.name) == SwitchFileKind.BASE
        }
        if (bases.isEmpty()) return null
        val best = bases.maxWith(compareBy<SafRomScanner.Doc> { it.sizeBytes }.thenByDescending { it.name.lowercase() })
        return ScannedItem(
            doc = best,
            relativePath = (prefix + folder.name + best.name).joinToString("/"),
            title = cleanTitle(folder.name),
        )
    }

    /** Lowercased filenames in [docs] that should be hidden because an `.m3u`, `.cue`, or `.gdi` owns them. */
    fun hiddenCompanionNames(
        docs: List<SafRomScanner.Doc>,
        system: SystemDef,
        readText: (SafRomScanner.Doc) -> String?,
    ): Set<String> {
        val hidden = HashSet<String>()
        val hasM3u = ".m3u" in system.extensions
        val hasCue = ".cue" in system.extensions
        val hasGdi = ".gdi" in system.extensions
        if (!hasM3u && !hasCue && !hasGdi) return hidden

        for (doc in docs) {
            if (doc.isDir || doc.name.startsWith(".")) continue
            val ext = SafRomScanner.extension(doc.name) ?: continue
            when {
                hasM3u && ext == ".m3u" -> {
                    hidden += parseM3uEntries(readText(doc).orEmpty())
                }
                hasCue && ext == ".cue" -> {
                    hidden += parseCueEntries(readText(doc).orEmpty())
                    val stem = doc.name.substring(0, doc.name.length - 4).lowercase()
                    hidden += "$stem.bin"
                }
                hasGdi && ext == ".gdi" -> {
                    hidden += parseGdiEntries(readText(doc).orEmpty())
                }
            }
        }
        return hidden
    }

    /**
     * If [folder] under `dreamcast` contains a `.m3u` (preferred) or `.gdi` directly inside it, returns one
     * [ScannedItem] titled from [folder]'s name.
     */
    fun pickDreamcastFolderGame(
        folder: SafRomScanner.Doc,
        children: List<SafRomScanner.Doc>,
        prefix: List<String>,
    ): ScannedItem? {
        val files = children.filter { !it.isDir && !it.name.startsWith(".") }
        val chosen = files.firstOrNull { SafRomScanner.extension(it.name) == ".m3u" }
            ?: files.firstOrNull { SafRomScanner.extension(it.name) == ".gdi" }
            ?: return null
        return ScannedItem(
            doc = chosen,
            relativePath = (prefix + folder.name + chosen.name).joinToString("/"),
            title = cleanTitle(folder.name),
        )
    }

    fun isPs3DirGame(dirName: String): Boolean = dirName.endsWith(".ps3", ignoreCase = true)
}
