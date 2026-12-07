package app.metro.launcher.core

import java.nio.charset.StandardCharsets

internal const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
internal val VALID_DEF_ID = Regex("^[a-z0-9_-]{1,64}$")
private val VALID_VOLUME = Regex("^[A-Za-z0-9_-]{1,64}$")
private val SPACES = Regex("\\s+")

internal fun hasControlOrTab(s: String): Boolean = app.metro.core.model.hasControlOrTab(s)

fun sanitizePersistedField(s: String, maxLen: Int = 256): String =
    app.metro.core.model.sanitizePersistedField(s, maxLen)

/**
 * The key of [relativePath] inside [system]'s folders: `rom:<system>/<path>`. Null for invalid system IDs or names
 * that would break a `\n`-joined pin list, a TSV line, or traverse directories (`..`).
 */
fun romKey(system: String, relativePath: String): AppKey? {
    if (!VALID_DEF_ID.matches(system)) return null
    val path = relativePath.trim().trimStart('/')
    if (path.isEmpty() || hasControlOrTab(path)) return null
    if (path.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null
    return AppKey("$ROM_KEY_PREFIX$system/$path")
}

private val GROUP = Regex("\\[[^]]*]|\\([^)]*\\)")

/** [fileName] without its extension and its `[..]` / `(..)` tag groups: "Game (USA) (v1.0).zip" -> "Game". */
fun cleanTitle(fileName: String): String {
    val name = fileName.trim()
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    return GROUP.replace(base, " ").replace(SPACES, " ").trim().ifEmpty { base.trim() }
}

private fun parseStorageDocId(documentId: String): Pair<String, List<String>>? {
    if (hasControlOrTab(documentId)) return null
    val colon = documentId.indexOf(':')
    if (colon <= 0) return null
    val volume = documentId.substring(0, colon)
    if (!volume.equals("primary", ignoreCase = true) && !VALID_VOLUME.matches(volume)) return null
    val rawRel = documentId.substring(colon + 1)
    if (rawRel.isEmpty()) return volume to emptyList()
    if (rawRel.startsWith('/') || rawRel.contains('\\')) return null
    val trimmed = rawRel.trimEnd('/')
    if (trimmed.isEmpty()) return null
    val segments = trimmed.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
    return volume to segments
}

/**
 * The raw path of a SAF document id: `primary:Emulation/x` -> `/storage/emulated/0/Emulation/x`; `1A2B-3C4D:y` ->
 * `/storage/1A2B-3C4D/y`. Null for non-external-storage providers, invalid volumes/segments, `.`/`..` traversal,
 * or documents outside [treeRootId].
 */
fun externalStoragePath(
    documentId: String,
    treeRootId: String? = null,
    authority: String? = EXTERNAL_STORAGE_AUTHORITY,
): String? {
    if (authority != null && authority != EXTERNAL_STORAGE_AUTHORITY) return null
    val (volume, segments) = parseStorageDocId(documentId) ?: return null
    if (treeRootId != null) {
        val (treeVol, treeSegments) = parseStorageDocId(treeRootId) ?: return null
        if (!volume.equals(treeVol, ignoreCase = true)) return null
        if (segments.size < treeSegments.size) return null
        for (i in treeSegments.indices) {
            if (segments[i] != treeSegments[i]) return null
        }
    }
    val root = if (volume.equals("primary", ignoreCase = true)) "/storage/emulated/0" else "/storage/$volume"
    return if (segments.isEmpty()) root else "$root/${segments.joinToString("/")}"
}

private val VITA_TITLE_ID = Regex("[A-Z]{4}\\d{5}")

/** The first Vita title id (`[A-Z]{4}\\d{5}`) in the content of a `.psvita` file. */
fun psvitaTitleId(content: String): String? = VITA_TITLE_ID.find(content)?.value

private const val SFO_MAGIC = 0x46535000L
private const val SFO_HEADER = 20

/**
 * The `TITLE` value of a PARAM.SFO (magic, version, key table, data table, entry count; 16-byte entries from 0x14,
 * R8). Null when the bytes are not an SFO, have no TITLE, or are truncated at any point.
 */
fun sfoTitle(bytes: ByteArray): String? {
    if (bytes.size < SFO_HEADER) return null
    return try {
        if (le32(bytes, 0) != SFO_MAGIC) return null
        val keyStart = le32(bytes, 8)
        val dataStart = le32(bytes, 12)
        val count = le32(bytes, 16)
        if (count < 0 || count > 4096) return null
        for (i in 0 until count.toInt()) {
            val entry = SFO_HEADER + i * 16L
            if (entry + 16 > bytes.size) return null
            val keyOffset = le16(bytes, entry)
            val length = le32(bytes, entry + 4)
            val dataOffset = le32(bytes, entry + 12)
            if (!keyIs(bytes, keyStart + keyOffset, "TITLE")) continue
            val start = dataStart + dataOffset
            if (length < 0 || start < 0 || start + length > bytes.size) return null
            val raw = bytes.copyOfRange(start.toInt(), (start + length).toInt())
            val nul = raw.indexOf(0)
            val text = String(if (nul >= 0) raw.copyOf(nul) else raw, StandardCharsets.UTF_8)
            return sanitizePersistedField(text, 128).ifEmpty { null }
        }
        null
    } catch (_: Exception) {
        null
    }
}

private fun le16(b: ByteArray, o: Long): Long {
    require(o >= 0 && o + 2 <= b.size)
    val i = o.toInt()
    return ((b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)).toLong()
}

private fun le32(b: ByteArray, o: Long): Long {
    require(o >= 0 && o + 4 <= b.size)
    return le16(b, o) or (le16(b, o + 2) shl 16)
}

private fun keyIs(bytes: ByteArray, at: Long, key: String): Boolean {
    val end = at + key.length
    if (at < 0 || end + 1 > bytes.size) return false
    for (i in key.indices) if (bytes[(at + i).toInt()].toInt() != key[i].code) return false
    return bytes[end.toInt()].toInt() == 0
}

/** The system whose id, name or one of whose folders is [folderName], ignoring case. */
fun matchSystem(folderName: String, systems: List<SystemDef>): SystemDef? {
    val name = folderName.trim()
    return systems.firstOrNull { s ->
        s.folders.any { it.equals(name, ignoreCase = true) } ||
            s.id.equals(name, ignoreCase = true) ||
            s.name.equals(name, ignoreCase = true)
    }
}

enum class SwitchFileKind { BASE, UPDATE, DLC }

private val SWITCH_TITLE_ID = Regex("\\[([0-9A-Fa-f]{15}[0-9A-Fa-fx])]")

/**
 * Classifies a Switch ROM filename by its bracketed 16-hex title ID (`x` read as `0`):
 * UPDATE when low 12 bits == 0x800; DLC when bit 12 is set or low 12 bits != 0; BASE otherwise.
 * A filename without a 16-hex title ID is treated as BASE.
 */
fun classifySwitchTitle(fileName: String): SwitchFileKind {
    val raw = SWITCH_TITLE_ID.find(fileName)?.groupValues?.get(1) ?: return SwitchFileKind.BASE
    val normalized = raw.replace('x', '0').replace('X', '0')
    val id = normalized.toULongOrNull(16) ?: return SwitchFileKind.BASE
    val low12 = id and 0xFFFuL
    val bit12 = (id shr 12) and 1uL
    return when {
        low12 == 0x800uL -> SwitchFileKind.UPDATE
        bit12 == 1uL || low12 != 0uL -> SwitchFileKind.DLC
        else -> SwitchFileKind.BASE
    }
}

private fun MutableSet<String>.addPathAndBasename(rawPath: String) {
    val clean = rawPath.trim().trim('"')
    if (clean.isEmpty()) return
    val lower = clean.replace('\\', '/').removePrefix("./").lowercase()
    add(lower)
    val base = lower.substringAfterLast('/')
    if (base.isNotEmpty()) add(base)
}

/** Extracts lowercased target paths and basenames from an `.m3u` playlist. */
fun parseM3uEntries(content: String): Set<String> {
    val out = HashSet<String>()
    for (raw in content.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        out.addPathAndBasename(line)
    }
    return out
}

private val CUE_FILE_LINE = Regex("""^\s*FILE\s+(?:"([^"]+)"|(\S+))""", RegexOption.IGNORE_CASE)

/** Extracts lowercased `FILE` targets and basenames from a `.cue` sheet. */
fun parseCueEntries(content: String): Set<String> {
    val out = HashSet<String>()
    for (line in content.lineSequence()) {
        val m = CUE_FILE_LINE.find(line) ?: continue
        val target = m.groupValues[1].ifEmpty { m.groupValues[2] }
        out.addPathAndBasename(target)
    }
    return out
}

private val GDI_TRACK_LINE = Regex("""^\s*\d+\s+\d+\s+\d+\s+\d+\s+(?:"([^"]+)"|(\S+))""")

/** Extracts lowercased track filenames and basenames from a `.gdi` disc descriptor. */
fun parseGdiEntries(content: String): Set<String> {
    val out = HashSet<String>()
    var sawCount = false
    for (raw in content.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        if (!sawCount) {
            sawCount = true
            continue
        }
        val m = GDI_TRACK_LINE.find(line) ?: continue
        val target = m.groupValues[1].ifEmpty { m.groupValues[2] }
        out.addPathAndBasename(target)
    }
    return out
}
