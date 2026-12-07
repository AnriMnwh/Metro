package app.metro.launcher.core

/** One installed emulator of a definition: [defId] is the [EmulatorDef] id, [packageName] the installed package. */
data class Emulator(val defId: String, val packageName: String, val label: String) {
    val id: String get() = "$defId|$packageName"
}

/** What [buildLaunchPlan] needs about the game file; [titleId] is a Vita title or a `.psvita` file's content. */
data class RomTarget(
    val documentUri: String?,
    val documentId: String?,
    val displayName: String,
    val titleId: String?,
    val treeRootId: String? = null,
    val treeAuthority: String? = EXTERNAL_STORAGE_AUTHORITY,
)

/** A launch intent, resolved from an [EmulatorDef] and a [RomTarget]; [grantUris] carry the read grant. */
data class LaunchPlan(
    val packageName: String,
    val activity: String,
    val action: String?,
    val categories: List<String>,
    val data: String?,
    val type: String?,
    val flags: Set<LaunchFlag>,
    val strings: Map<String, String>,
    val stringArrays: Map<String, List<String>>,
    val booleans: Map<String, Boolean>,
    val grantUris: List<String>,
)

// Escaped closing brace: ICU (Android) rejects the bare one the JVM accepts.
private val PLACEHOLDER = Regex("\\{([a-z]+)\\}")

private fun withoutExtension(displayName: String): String {
    val dot = displayName.lastIndexOf('.')
    return if (dot > 0) displayName.substring(0, dot) else displayName
}

/**
 * Resolves [def] for [rom] in [pkg]. Null when a placeholder the definition uses has no value: `{path}` without a raw
 * path, `{uri}` without a document URI, `{titleid}` without a title id, or an unknown placeholder.
 *
 * `{name}` is the display name without its extension and `{file}` the full display name. `{uri}` anywhere in [def] adds
 * the document URI to [LaunchPlan.grantUris]. String arrays are split on ',' when the definition is parsed, so a
 * substituted value may contain a comma without becoming two parameters.
 */
fun buildLaunchPlan(def: EmulatorDef, pkg: String, rom: RomTarget): LaunchPlan? {
    val values = mapOf(
        "uri" to rom.documentUri,
        "path" to rom.documentId?.let { externalStoragePath(it, rom.treeRootId, rom.treeAuthority) },
        "name" to withoutExtension(rom.displayName),
        "file" to rom.displayName,
        "titleid" to rom.titleId,
        "package" to pkg,
    )

    var grant = false

    fun sub(template: String): String? {
        if ("{uri}" in template) grant = true
        var missing = false
        val out = PLACEHOLDER.replace(template) { m ->
            val v = values[m.groupValues[1]]
            if (v == null) missing = true
            v.orEmpty()
        }
        return if (missing) null else out
    }

    val action = if (def.action == null) null else (sub(def.action) ?: return null)
    val data = if (def.data == null) null else (sub(def.data) ?: return null)
    val type = if (def.type == null) null else (sub(def.type) ?: return null)

    val categories = ArrayList<String>(def.categories.size)
    for (c in def.categories) categories += sub(c) ?: return null

    val strings = LinkedHashMap<String, String>()
    val arrays = LinkedHashMap<String, List<String>>()
    val booleans = LinkedHashMap<String, Boolean>()
    if (def.id == "aps3e" && rom.displayName.endsWith(".ps3", ignoreCase = true)) {
        val dirPath = values["path"] ?: return null
        strings["game_dir"] = dirPath
    } else {
        for (e in def.extras) when (e) {
            is ExtraDef.Str -> strings[e.name] = sub(e.template) ?: return null
            is ExtraDef.StrArray -> arrays[e.name] = e.templates.map { sub(it) ?: return null }
            is ExtraDef.Bool -> booleans[e.name] = e.value
        }
    }

    return LaunchPlan(
        packageName = pkg,
        activity = def.activity,
        action = action,
        categories = categories,
        data = data,
        type = type,
        flags = def.flags,
        strings = strings,
        stringArrays = arrays,
        booleans = booleans,
        grantUris = if (grant) listOfNotNull(rom.documentUri) else emptyList(),
    )
}

sealed interface RomLogRecord {
    val atMs: Long
    val packageName: String

    data class Launch(
        override val atMs: Long,
        override val packageName: String,
        val romId: String,
        val title: String,
    ) : RomLogRecord

    data class End(override val atMs: Long, override val packageName: String) : RomLogRecord
}

/** The newest Launch for [pkg] at or after [bootMs] with no later End; null when the task is gone or pre-boot. */
fun runningLaunch(pkg: String, log: List<RomLogRecord>, bootMs: Long): RomLogRecord.Launch? {
    var last: RomLogRecord.Launch? = null
    var ended = false
    for (r in log.sortedBy { it.atMs }) {
        if (r.packageName != pkg) continue
        when (r) {
            is RomLogRecord.Launch -> {
                last = r
                ended = false
            }
            is RomLogRecord.End -> ended = true
        }
    }
    val launch = last ?: return null
    return if (!ended && launch.atMs >= bootMs) launch else null
}

fun shouldResume(romId: String, pkg: String, log: List<RomLogRecord>, bootMs: Long): Boolean =
    runningLaunch(pkg, log, bootMs)?.romId == romId
