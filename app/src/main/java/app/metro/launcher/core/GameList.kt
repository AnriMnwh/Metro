package app.metro.launcher.core

/** True when [packageName] matches one of [portPrefixes] (a trailing `*` is a wildcard; otherwise exact). */
private fun isPort(packageName: String, portPrefixes: List<String>): Boolean {
    if (packageName.isEmpty()) return false
    return portPrefixes.any { p ->
        when {
            p.endsWith("*") -> packageName.startsWith(p.dropLast(1))
            else -> packageName == p
        }
    }
}

/**
 * [apps] and [roms], each already sorted by [order], merged linearly into one [order]-sorted list. An app whose
 * package matches a port prefix becomes a game. Keys stay unique: an app wins over a ROM with the same key, and of
 * two such ROM rows the first wins.
 */
fun mergeGames(
    apps: List<AppEntry>,
    roms: List<AppEntry>,
    portPrefixes: List<String>,
    order: Comparator<AppEntry>,
): List<AppEntry> {
    val ports = if (portPrefixes.isEmpty()) apps else apps.map {
        if (!it.isGame && isPort(it.packageName, portPrefixes)) it.copy(isGame = true) else it
    }
    val appKeys: Set<AppKey> = if (roms.isEmpty()) emptySet() else ports.mapTo(HashSet(ports.size)) { it.key }
    val out = ArrayList<AppEntry>(ports.size + roms.size)
    val seen = HashSet<AppKey>(roms.size)
    var i = 0
    var j = 0
    while (i < ports.size || j < roms.size) {
        if (j >= roms.size || (i < ports.size && order.compare(ports[i], roms[j]) <= 0)) {
            out += ports[i++]
        } else {
            val r = roms[j++]
            if (r.key !in appKeys && seen.add(r.key)) out += r
        }
    }
    return out
}
