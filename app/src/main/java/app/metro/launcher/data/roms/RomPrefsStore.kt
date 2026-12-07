package app.metro.launcher.data.roms

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.metro.launcher.core.RomRoot
import app.metro.launcher.core.hasControlOrTab
import app.metro.launcher.core.sanitizePersistedField
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Everything the ROM library keeps in `metroDataStore`: the roots, the per-system defaults and the per-game choices. */
data class RomPrefsData(
    val roots: List<RomRoot>,
    val defaults: Map<String, String>,
    val games: Map<String, String>,
)

/**
 * The ROM side of the metro DataStore. `rom_roots` holds one `treeUri <tab> label` per line, `rom_defaults` and
 * `rom_emulator` one `<key> <tab> <Emulator.id>` per line. Roots read back as available; availability is what the last
 * scan found and is never persisted. Damaged lines are skipped.
 */
class RomPrefsStore(private val store: DataStore<Preferences>) {
    private val rootsKey = stringPreferencesKey("rom_roots")
    private val defaultsKey = stringPreferencesKey("rom_defaults")
    private val gamesKey = stringPreferencesKey("rom_emulator")

    val data: Flow<RomPrefsData> = store.data.map {
        RomPrefsData(decodeRoots(it[rootsKey]), decodePairs(it[defaultsKey]), decodePairs(it[gamesKey]))
    }

    suspend fun snapshot(): RomPrefsData = data.first()

    suspend fun addRoot(root: RomRoot) {
        if (hasControlOrTab(root.treeUri) || root.treeUri.isEmpty()) return
        val safeLabel = sanitizePersistedField(root.label, 128).ifEmpty { root.treeUri }
        store.edit { p ->
            val roots = decodeRoots(p[rootsKey])
            if (roots.none { it.treeUri == root.treeUri }) {
                p[rootsKey] = encodeRoots(roots + RomRoot(root.treeUri, safeLabel, true))
            }
        }
    }

    suspend fun removeRoot(treeUri: String) {
        store.edit { p ->
            val roots = decodeRoots(p[rootsKey])
            if (roots.any { it.treeUri == treeUri }) {
                p[rootsKey] = encodeRoots(roots.filter { it.treeUri != treeUri })
            }
        }
    }

    suspend fun setDefault(system: String, emulatorId: String?) = editPair(defaultsKey, system, emulatorId)

    suspend fun setGame(key: String, emulatorId: String?) = editPair(gamesKey, key, emulatorId)

    private suspend fun editPair(key: Preferences.Key<String>, name: String, value: String?) {
        if (hasControlOrTab(name) || name.isEmpty()) return
        if (value != null && (hasControlOrTab(value) || value.isEmpty())) return
        store.edit { p ->
            val map = LinkedHashMap(decodePairs(p[key]))
            if (value == null) map.remove(name) else map[name] = value
            p[key] = encodePairs(map)
        }
    }

    companion object {
        fun encodeRoots(roots: List<RomRoot>): String =
            roots.joinToString("\n") { "${it.treeUri}\t${it.label}" }

        fun decodeRoots(text: String?): List<RomRoot> {
            if (text.isNullOrEmpty()) return emptyList()
            val out = ArrayList<RomRoot>()
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val uri = line.substring(0, tab)
                val label = line.substring(tab + 1).ifEmpty { uri }
                if (out.none { it.treeUri == uri }) out += RomRoot(uri, label, true)
            }
            return out
        }

        fun encodePairs(map: Map<String, String>): String =
            map.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}\t${it.value}" }

        fun decodePairs(text: String?): Map<String, String> {
            if (text.isNullOrEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) continue
                out[line.substring(0, tab)] = line.substring(tab + 1)
            }
            return out
        }
    }
}
