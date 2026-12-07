package app.metro.launcher.data.prefs

import app.metro.launcher.core.AppKey

/** Pure list logic behind [DataStoreLibraryStore]; lists are persisted as '\n'-joined strings. */
object PinList {
    const val MAX_RECENTS = 20

    fun pin(list: List<AppKey>, key: AppKey): List<AppKey> = listOf(key) + list.filter { it != key }

    fun unpin(list: List<AppKey>, key: AppKey): List<AppKey> = list.filter { it != key }

    /** No-op when [key] is not in the list. */
    fun moveToFront(list: List<AppKey>, key: AppKey): List<AppKey> =
        if (key in list) pin(list, key) else list

    fun recordLaunch(list: List<AppKey>, key: AppKey): List<AppKey> = pin(list, key).take(MAX_RECENTS)

    fun prune(list: List<AppKey>, keep: (AppKey) -> Boolean): List<AppKey> = list.filter(keep)

    fun pruneSet(set: Set<AppKey>, keep: (AppKey) -> Boolean): Set<AppKey> = set.filterTo(LinkedHashSet(), keep)

    fun pruneOverrides(map: Map<AppKey, Boolean>, keep: (AppKey) -> Boolean): Map<AppKey, Boolean> =
        map.filterKeys(keep)

    fun encode(list: Collection<AppKey>): String = list.joinToString("\n") { it.value }

    fun decode(raw: String?): List<AppKey> =
        if (raw.isNullOrEmpty()) emptyList() else raw.split('\n').filter { it.isNotEmpty() }.map(::AppKey)

    fun encodeOverrides(map: Map<AppKey, Boolean>): String =
        map.entries.joinToString("\n") { "${it.key.value}=${if (it.value) 1 else 0}" }

    fun decodeOverrides(raw: String?): Map<AppKey, Boolean> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<AppKey, Boolean>()
        for (line in raw.split('\n')) {
            val i = line.lastIndexOf('=')
            if (i <= 0) continue
            when (line.substring(i + 1)) {
                "1" -> out[AppKey(line.substring(0, i))] = true
                "0" -> out[AppKey(line.substring(0, i))] = false
            }
        }
        return out
    }
}
