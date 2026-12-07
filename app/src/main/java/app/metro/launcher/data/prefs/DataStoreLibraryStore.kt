package app.metro.launcher.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.LibraryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

/**
 * The single DataStore file ('metro') shared by the library and settings stores. A corrupt file is replaced by empty
 * prefs (defaults) instead of throwing on every read and leaving the launcher unable to start.
 */
val Context.metroDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "metro",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * The lists are shared in [scope] with the latest value replayed, so a UI rebuilt while the process lives (Metro's DEEP
 * in-game mode drops its composition) renders them in its first frame instead of one frame later.
 */
class DataStoreLibraryStore(private val store: DataStore<Preferences>, scope: CoroutineScope) : LibraryStore {
    private val pinsKey = stringPreferencesKey("pins")
    private val recentsKey = stringPreferencesKey("recents")
    private val hiddenKey = stringPreferencesKey("hidden")
    private val overridesKey = stringPreferencesKey("game_overrides")

    override val pins: Flow<List<AppKey>> = store.data.map { PinList.decode(it[pinsKey]) }.distinctUntilChanged().shared(scope)
    override val recents: Flow<List<AppKey>> = store.data.map { PinList.decode(it[recentsKey]) }.distinctUntilChanged().shared(scope)
    override val hidden: Flow<Set<AppKey>> =
        store.data.map { PinList.decode(it[hiddenKey]).toSet() }.distinctUntilChanged().shared(scope)
    override val gameOverrides: Flow<Map<AppKey, Boolean>> =
        store.data.map { PinList.decodeOverrides(it[overridesKey]) }.distinctUntilChanged().shared(scope)

    override suspend fun pin(key: AppKey) = editList(pinsKey) { PinList.pin(it, key) }
    override suspend fun unpin(key: AppKey) = editList(pinsKey) { PinList.unpin(it, key) }
    override suspend fun moveToFront(key: AppKey) = editList(pinsKey) { PinList.moveToFront(it, key) }
    override suspend fun recordLaunch(key: AppKey) = editList(recentsKey) { PinList.recordLaunch(it, key) }

    override suspend fun prune(keep: (AppKey) -> Boolean) {
        store.edit { p ->
            p[pinsKey] = PinList.encode(PinList.prune(PinList.decode(p[pinsKey]), keep))
            p[recentsKey] = PinList.encode(PinList.prune(PinList.decode(p[recentsKey]), keep))
            p[hiddenKey] = PinList.encode(PinList.pruneSet(PinList.decode(p[hiddenKey]).toSet(), keep))
            p[overridesKey] = PinList.encodeOverrides(PinList.pruneOverrides(PinList.decodeOverrides(p[overridesKey]), keep))
        }
    }

    override suspend fun setHidden(key: AppKey, hidden: Boolean) = editList(hiddenKey) {
        if (hidden) PinList.pin(it, key) else PinList.unpin(it, key)
    }

    override suspend fun setGameOverride(key: AppKey, isGame: Boolean?) {
        store.edit { p ->
            val map = LinkedHashMap(PinList.decodeOverrides(p[overridesKey]))
            if (isGame == null) map.remove(key) else map[key] = isGame
            p[overridesKey] = PinList.encodeOverrides(map)
        }
    }

    private suspend fun editList(key: Preferences.Key<String>, op: (List<AppKey>) -> List<AppKey>) {
        store.edit { p -> p[key] = PinList.encode(op(PinList.decode(p[key]))) }
    }
}

/** Shares a store flow for the process lifetime, replaying its latest value to new collectors. */
internal fun <T> Flow<T>.shared(scope: CoroutineScope): Flow<T> = shareIn(scope, SharingStarted.Eagerly, replay = 1)
