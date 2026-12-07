package app.metro.launcher.core

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Definitions.

data class SystemDef(
    val id: String,
    val name: String,
    val folders: List<String>,
    val extensions: Set<String>,
    val ignore: Regex?,
    val emulators: List<String>,
)

enum class LaunchFlag { CLEAR_TASK, CLEAR_TOP }

sealed interface ExtraDef {
    val name: String

    data class Str(override val name: String, val template: String) : ExtraDef

    /** Templates split on ',' when parsed, so a substituted value may contain a comma. */
    data class StrArray(override val name: String, val templates: List<String>) : ExtraDef

    data class Bool(override val name: String, val value: Boolean) : ExtraDef
}

data class EmulatorDef(
    val id: String,
    val name: String,
    val packages: List<String>,
    val activity: String,
    val action: String?,
    val categories: List<String>,
    val data: String?,
    val type: String?,
    val flags: Set<LaunchFlag>,
    val extras: List<ExtraDef>,
    val resume: Boolean = true,
)

data class Definitions(
    val systems: List<SystemDef>,
    val emulators: Map<String, EmulatorDef>,
    val portPrefixes: List<String>,
)

data class DefError(val source: String, val line: Int, val message: String)

data class DefParse(val defs: Definitions, val errors: List<DefError>)

/** Placeholders that [buildLaunchPlan] can substitute. */
val PLACEHOLDER_NAMES = setOf("uri", "path", "name", "file", "titleid", "package")

private const val MAX_DISPLAY_NAME = 128
private const val MAX_LIST_ITEMS = 64
private const val MAX_IGNORE_LEN = 200
private val VALID_PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
private val VALID_ACTIVITY = Regex("^[A-Za-z0-9_.$]{1,256}$")
private val SAFE_DATA_TEMPLATES = setOf("{uri}", "{path}")
private val SAFE_OVERLAY_ACTIONS = setOf(
    "android.intent.action.VIEW",
    "android.intent.action.MAIN",
    "android.nfc.action.TECH_DISCOVERED",
)

private class Section(val kind: String, val id: String, val line: Int) {
    val values = LinkedHashMap<String, String>()
    val lines = HashMap<String, Int>()
}

/**
 * Parses an INI subset: `[system <id>]`, `[emulator <id>]` and `[ports]` sections, `key = value` lines, `#` comments
 * (whole-line and trailing), and blank lines. A section in [text] replaces the same-id section of [base]; an invalid
 * section is dropped, [base]'s is kept and the problem is reported with its line. Never throws.
 *
 * Keys — system: name, folders, extensions, ignore, emulators. Emulator: name, packages, activity, action, category,
 * data, type, flags, resume, `extra.<name>`, `extra-array.<name>`, `extra-bool.<name>`. Ports: packages (prefixes,
 * trailing `*`). Unknown keys in a section make it invalid; an unknown key in `[ports]` is ignored.
 */
fun parseDefinitions(text: String, source: String, base: Definitions? = null): DefParse {
    val errors = ArrayList<DefError>()
    val sections = ArrayList<Section>()
    var current: Section? = null

    fun fail(line: Int, message: String) {
        errors += DefError(source, line, message)
        current?.let { sections.remove(it) }
        current = null
    }

    text.lineSequence().forEachIndexed { index, raw ->
        val lineNo = index + 1
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) return@forEachIndexed
        if (line.startsWith("[")) {
            if (!line.endsWith("]")) {
                current = null
                errors += DefError(source, lineNo, "unterminated section header")
                return@forEachIndexed
            }
            val head = line.substring(1, line.length - 1).trim()
            val sp = head.indexOf(' ')
            val kind = (if (sp < 0) head else head.substring(0, sp)).lowercase()
            val id = if (sp < 0) "" else head.substring(sp + 1).trim()
            val known = when (kind) {
                "system", "emulator" -> VALID_DEF_ID.matches(id)
                "ports" -> id.isEmpty()
                else -> false
            }
            if (!known) {
                current = null
                errors += DefError(source, lineNo, "invalid or unknown section [$head]")
                return@forEachIndexed
            }
            val s = Section(kind, id, lineNo)
            sections += s
            current = s
            return@forEachIndexed
        }
        val eq = line.indexOf('=')
        val s = current ?: run {
            errors += DefError(source, lineNo, "value outside a section")
            return@forEachIndexed
        }
        if (eq <= 0) {
            fail(lineNo, "not key = value")
            return@forEachIndexed
        }
        val key = line.substring(0, eq).trim()
        val value = line.substring(eq + 1).trim()
        if (key.isEmpty()) {
            fail(lineNo, "empty key")
            return@forEachIndexed
        }
        if (hasControlOrTab(key) || hasControlOrTab(value)) {
            fail(lineNo, "control character in '$key'")
            return@forEachIndexed
        }
        if (key in s.values) {
            fail(lineNo, "duplicate key '$key'")
            return@forEachIndexed
        }
        s.values[key] = value
        s.lines[key] = lineNo
    }

    val systems = LinkedHashMap<String, SystemDef>()
    base?.systems?.forEach { systems[it.id] = it }
    val emulators = LinkedHashMap<String, EmulatorDef>()
    base?.emulators?.forEach { (k, v) -> emulators[k] = v }
    var ports: List<String> = base?.portPrefixes ?: emptyList()

    val allowedOverlayTargets = if (base != null) {
        HashMap<Pair<String, String>, String?>().apply {
            for (e in base.emulators.values) {
                for (pkg in e.packages) put(pkg to e.activity, e.action)
            }
        }
    } else {
        null
    }

    for (s in sections) {
        val reported = errors.size
        val built = when (s.kind) {
            "system" -> buildSystem(s, s.lines, errors, source, isOverlay = base != null)?.let { systems[it.id] = it; it }
            "emulator" -> buildEmulator(s, s.lines, errors, source, allowedOverlayTargets)?.let { emulators[it.id] = it; it }
            else -> buildPorts(s).also { ports = it }
        }
        if (built == null && errors.size == reported) {
            errors += DefError(source, s.line, "section [${s.kind} ${s.id}] ignored")
        }
    }

    return DefParse(Definitions(systems.values.toList(), emulators, ports), errors)
}

private fun Section.list(key: String): List<String> =
    values[key]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(MAX_LIST_ITEMS) ?: emptyList()

internal fun isSafeOverlayRegex(pattern: String): Boolean {
    if (pattern.length > MAX_IGNORE_LEN) return false
    val groupQuantified = ArrayList<Boolean>()
    val groupHasAlt = ArrayList<Boolean>()
    var inClass = false
    var classStartIndex = -1
    var escaped = false
    var lastWasQuantifier = false
    var i = 0
    while (i < pattern.length) {
        val ch = pattern[i]
        if (escaped) {
            if (ch in '1'..'9') return false // backreference
            escaped = false
            lastWasQuantifier = false
            i++
            continue
        }
        if (ch == '\\') {
            escaped = true
            i++
            continue
        }
        if (inClass) {
            if (ch == ']' && i > classStartIndex) inClass = false
            lastWasQuantifier = false
            i++
            continue
        }
        when (ch) {
            '[' -> {
                inClass = true
                classStartIndex = if (pattern.getOrNull(i + 1) == '^') i + 2 else i + 1
                lastWasQuantifier = false
            }
            '(' -> {
                if (i + 1 < pattern.length && pattern[i + 1] == '?') {
                    val c2 = pattern.getOrNull(i + 2)
                    if (c2 == '=' || c2 == '!' || c2 == '<') return false // lookaround
                }
                groupQuantified.add(false)
                groupHasAlt.add(false)
                lastWasQuantifier = false
            }
            ')' -> {
                val hadQuant = if (groupQuantified.isNotEmpty()) groupQuantified.removeAt(groupQuantified.lastIndex) else false
                val hadAlt = if (groupHasAlt.isNotEmpty()) groupHasAlt.removeAt(groupHasAlt.lastIndex) else false
                val risky = hadQuant || hadAlt
                val next = pattern.getOrNull(i + 1)
                if (risky && (next == '+' || next == '*' || next == '{' || next == '?')) return false
                if (risky && groupQuantified.isNotEmpty()) groupQuantified[groupQuantified.lastIndex] = true
                lastWasQuantifier = false
            }
            '|' -> {
                if (groupHasAlt.isNotEmpty()) groupHasAlt[groupHasAlt.lastIndex] = true
                lastWasQuantifier = false
            }
            '+', '*', '{' -> {
                if (lastWasQuantifier) return false
                for (g in groupQuantified.indices) groupQuantified[g] = true
                lastWasQuantifier = true
            }
            '?' -> {
                if (lastWasQuantifier) {
                    // Lazy modifier (`*?`, `+?`, `??`).
                    lastWasQuantifier = false
                } else {
                    for (g in groupQuantified.indices) groupQuantified[g] = true
                    lastWasQuantifier = true
                }
            }
            else -> lastWasQuantifier = false
        }
        i++
    }
    return !inClass && !escaped
}

private fun badPlaceholders(vararg values: String?): String? {
    // ICU (Android) rejects the unescaped closing brace; the JVM accepts it, so only a device run caught this.
    val re = Regex("\\{([^}]*)\\}")
    for (v in values) {
        if (v == null) continue
        for (m in re.findAll(v)) {
            val n = m.groupValues[1]
            if (n !in PLACEHOLDER_NAMES) return n
        }
    }
    return null
}

private fun buildSystem(
    s: Section,
    lines: Map<String, Int>,
    errors: MutableList<DefError>,
    source: String,
    isOverlay: Boolean,
): SystemDef? {
    val known = setOf("name", "folders", "extensions", "ignore", "emulators")
    s.values.keys.firstOrNull { it !in known }?.let {
        errors += DefError(source, lines[it] ?: s.line, "unknown system key '$it'")
        return null
    }
    val ignore = s.values["ignore"]?.let {
        if (isOverlay && !isSafeOverlayRegex(it)) {
            errors += DefError(source, lines["ignore"] ?: s.line, "unsafe ignore regex")
            return null
        }
        try {
            Regex(it)
        } catch (_: Exception) {
            errors += DefError(source, lines["ignore"] ?: s.line, "bad ignore regex")
            return null
        }
    }
    return SystemDef(
        id = s.id,
        name = sanitizePersistedField(s.values["name"] ?: s.id, MAX_DISPLAY_NAME).ifEmpty { s.id },
        folders = s.list("folders").ifEmpty { listOf(s.id) },
        extensions = s.list("extensions").map { if (it.startsWith('.')) it.lowercase() else ".${it.lowercase()}" }.toSet(),
        ignore = ignore,
        emulators = s.list("emulators"),
    )
}

private fun buildEmulator(
    s: Section,
    lines: Map<String, Int>,
    errors: MutableList<DefError>,
    source: String,
    allowedOverlayTargets: Map<Pair<String, String>, String?>?,
): EmulatorDef? {
    val simple = setOf("name", "packages", "activity", "action", "category", "data", "type", "flags", "resume")
    val extras = ArrayList<ExtraDef>()
    for ((key, value) in s.values) {
        when {
            key in simple -> Unit
            key.startsWith("extra-array.") -> {
                val name = key.removePrefix("extra-array.")
                if (name.isEmpty()) return err(errors, source, s.line, "empty extra name")
                if (extras.size >= MAX_LIST_ITEMS) return err(errors, source, s.line, "too many extras")
                extras += ExtraDef.StrArray(name, value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_LIST_ITEMS))
            }
            key.startsWith("extra-bool.") -> {
                val name = key.removePrefix("extra-bool.")
                if (name.isEmpty()) return err(errors, source, s.line, "empty extra name")
                if (extras.size >= MAX_LIST_ITEMS) return err(errors, source, s.line, "too many extras")
                val b = when (value.lowercase()) {
                    "true", "1", "yes" -> true
                    "false", "0", "no" -> false
                    else -> return err(errors, source, s.line, "extra-bool.$name is not true/false")
                }
                extras += ExtraDef.Bool(name, b)
            }
            key.startsWith("extra.") -> {
                val name = key.removePrefix("extra.")
                if (name.isEmpty()) return err(errors, source, s.line, "empty extra name")
                if (extras.size >= MAX_LIST_ITEMS) return err(errors, source, s.line, "too many extras")
                extras += ExtraDef.Str(name, value)
            }
            else -> return err(errors, source, lines[key] ?: s.line, "unknown emulator key '$key'")
        }
    }
    val packages = s.list("packages")
    for (pkg in packages) {
        if (pkg.length > 200 || !VALID_PKG.matches(pkg)) {
            return err(errors, source, lines["packages"] ?: s.line, "invalid package '$pkg'")
        }
    }
    val activity = s.values["activity"]?.takeIf { it.isNotEmpty() }
        ?: return err(errors, source, s.line, "no activity")
    if (!VALID_ACTIVITY.matches(activity)) {
        return err(errors, source, lines["activity"] ?: s.line, "invalid activity '$activity'")
    }
    val action = s.values["action"]?.takeIf { it.isNotEmpty() }
    val data = s.values["data"]?.takeIf { it.isNotEmpty() }
    if (data != null && data !in SAFE_DATA_TEMPLATES) {
        return err(errors, source, lines["data"] ?: s.line, "invalid data template '$data'")
    }
    if (allowedOverlayTargets != null) {
        if (packages.isEmpty() || packages.any { (it to activity) !in allowedOverlayTargets }) {
            return err(errors, source, s.line, "overlay cannot target unapproved package/activity")
        }
        if (action != null && action !in SAFE_OVERLAY_ACTIONS && packages.any { allowedOverlayTargets[it to activity] != action }) {
            return err(errors, source, lines["action"] ?: s.line, "overlay action not allowed")
        }
    }
    val flags = s.list("flags").map { f ->
        when (f.uppercase()) {
            "CLEAR_TASK" -> LaunchFlag.CLEAR_TASK
            "CLEAR_TOP" -> LaunchFlag.CLEAR_TOP
            else -> return err(errors, source, s.line, "unknown flag '$f'")
        }
    }.toSet()
    val resume = when (s.values["resume"]?.lowercase()) {
        null, "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> return err(errors, source, s.line, "resume is not true/false")
    }
    badPlaceholders(
        action, data, s.values["type"],
        *(extras.filterIsInstance<ExtraDef.Str>().map { it.template } +
            extras.filterIsInstance<ExtraDef.StrArray>().flatMap { it.templates }).toTypedArray(),
    )?.let { return err(errors, source, s.line, "unknown placeholder {$it}") }

    return EmulatorDef(
        id = s.id,
        name = sanitizePersistedField(s.values["name"] ?: s.id, MAX_DISPLAY_NAME).ifEmpty { s.id },
        packages = packages,
        activity = activity,
        action = action,
        categories = s.list("category"),
        data = data,
        type = s.values["type"]?.takeIf { it.isNotEmpty() },
        flags = flags,
        extras = extras,
        resume = resume,
    )
}

private fun buildPorts(s: Section): List<String> = s.list("packages")

private inline fun <T> err(errors: MutableList<DefError>, source: String, line: Int, message: String): T? {
    errors += DefError(source, line, message)
    return null
}

// Library.

data class RomRoot(val treeUri: String, val label: String, val available: Boolean)

data class RomSystemStatus(val def: SystemDef, val games: Int, val installed: List<Emulator>, val default: Emulator?)

data class RunningRom(val key: AppKey, val title: String)

/** The ROM side of the graph. [RomLibrary.Off] is the permanent feature-off state. */
interface RomLibrary {
    /** null = not loaded or released; launchable systems only. */
    val entries: StateFlow<List<AppEntry>?>
    val portPrefixes: StateFlow<List<String>>
    val roots: StateFlow<List<RomRoot>>
    val systems: StateFlow<List<RomSystemStatus>>
    val unlaunchable: StateFlow<Int>
    val errors: StateFlow<List<DefError>>
    val scanning: StateFlow<Boolean>

    /** Idempotent: starts the IO index load when [entries] is null. */
    fun load()

    /** Drops [entries] and the loaded definitions, for a DEEP sleep. */
    fun release()

    fun initialFolderUri(): Uri?

    suspend fun addRoot(treeUri: Uri): Boolean
    suspend fun removeRoot(treeUri: String)
    suspend fun refresh()

    fun emulatorsFor(key: AppKey): List<Emulator>

    /** Per-game choice, then the system default, then the first installed emulator in definition order. */
    fun currentEmulator(key: AppKey): Emulator?

    suspend fun setSystemDefault(system: String, emulator: Emulator?)

    /** Resumes when [shouldResume] and the emulator's definition allow it, else starts fresh; records recents. */
    fun launch(key: AppKey): Boolean

    /** Saves the per-game choice (null clears it) and always launches fresh. */
    fun playWith(key: AppKey, emulator: Emulator?): Boolean

    /** Reads the launch log on IO; null when no ROM is running in [packageName]. */
    suspend fun running(packageName: String): RunningRom?

    fun markEnded(packageName: String)

    suspend fun launchesSince(ms: Long): List<RomLogRecord>

    /** The launcher key of the ROM's current emulator; in-memory only. */
    fun emulatorArtKey(key: AppKey): AppKey?

    /** Empty flows, no-ops, false/null returns: no IO and no allocation of any definition. */
    object Off : RomLibrary {
        private val none = MutableStateFlow<List<AppEntry>?>(null)
        private val nothing = MutableStateFlow<List<RomRoot>>(emptyList())
        private val noSystem = MutableStateFlow<List<RomSystemStatus>>(emptyList())
        private val noErrors = MutableStateFlow<List<DefError>>(emptyList())
        private val noPrefixes = MutableStateFlow<List<String>>(emptyList())

        override val entries: StateFlow<List<AppEntry>?> = none.asStateFlow()
        override val portPrefixes: StateFlow<List<String>> = noPrefixes.asStateFlow()
        override val roots: StateFlow<List<RomRoot>> = nothing.asStateFlow()
        override val systems: StateFlow<List<RomSystemStatus>> = noSystem.asStateFlow()
        override val unlaunchable: StateFlow<Int> = MutableStateFlow(0).asStateFlow()
        override val errors: StateFlow<List<DefError>> = noErrors.asStateFlow()
        override val scanning: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

        override fun load() = Unit
        override fun release() = Unit
        override fun initialFolderUri(): Uri? = null
        override suspend fun addRoot(treeUri: Uri): Boolean = false
        override suspend fun removeRoot(treeUri: String) = Unit
        override suspend fun refresh() = Unit
        override fun emulatorsFor(key: AppKey): List<Emulator> = emptyList()
        override fun currentEmulator(key: AppKey): Emulator? = null
        override suspend fun setSystemDefault(system: String, emulator: Emulator?) = Unit
        override fun launch(key: AppKey): Boolean = false
        override fun playWith(key: AppKey, emulator: Emulator?): Boolean = false
        override suspend fun running(packageName: String): RunningRom? = null
        override fun markEnded(packageName: String) = Unit
        override suspend fun launchesSince(ms: Long): List<RomLogRecord> = emptyList()
        override fun emulatorArtKey(key: AppKey): AppKey? = null
    }
}
