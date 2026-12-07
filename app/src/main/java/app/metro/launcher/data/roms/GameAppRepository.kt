package app.metro.launcher.data.roms

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppRepository
import app.metro.launcher.core.RomLibrary
import app.metro.launcher.core.isRom
import app.metro.launcher.core.mergeGames
import app.metro.launcher.data.apps.AppEntryComparator
import app.metro.launcher.data.apps.LauncherAppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/**
 * The [AppRepository] the UI sees: [launcher]'s apps merged with the ROM library's entries while the `roms` feature is
 * on, and the launcher's list alone while it is off. While the feature is on and the library has not loaded (or was
 * released for a DEEP sleep) nothing is emitted, so the last list stays on screen until the merged one is ready;
 * [settled] reports whether that has happened.
 *
 * The switch is [app.metro.launcher.core.gate]'s behaviour written over flows: its `off` value cannot express a live
 * launcher list, so the off branch is the launcher's flow itself.
 *
 * ROM entries are never installed packages: [openAppInfo] and [requestUninstall] do nothing for them, and [launch]
 * goes to the library so a running game resumes instead of the emulator's own launcher entry being started.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GameAppRepository(
    private val launcher: LauncherAppRepository,
    private val roms: () -> RomLibrary,
    romsOn: Flow<Boolean>,
    scope: CoroutineScope,
) : AppRepository {
    private val _apps = MutableStateFlow(launcher.apps.value)
    override val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    /**
     * False until [romsOn]'s first value has been applied, then true while the feature is off or the last emission
     * included the loaded ROM entries. The first frame is held on it, so an unknown state must not read as settled.
     */
    private val _settled = MutableStateFlow(false)
    override val settled: StateFlow<Boolean> = _settled.asStateFlow()

    /** Written only from the collector below; read by [release], both on the main thread. */
    @Volatile private var romsOnNow = false

    init {
        scope.launch {
            romsOn.distinctUntilChanged()
                .flatMapLatest { on ->
                    romsOnNow = on
                    if (on) merged() else launcher.apps
                }
                .collect {
                    _apps.value = it
                    _settled.value = true
                }
        }
    }

    /** Applies the ROM entries over the launcher list; emits nothing until the library's index has loaded. */
    private fun merged(): Flow<List<AppEntry>> {
        val library = roms()
        return combine(
            launcher.apps,
            library.entries.onStart { library.load() },
            library.portPrefixes,
        ) { apps, entries, ports -> entries?.let { mergeGames(apps, it, ports, AppEntryComparator) } }
            .filterNotNull()
            .onStart { _settled.value = false }
    }

    /**
     * Drops the ROM entries from [apps] (DEEP sleep): the launcher's list is shown and, while the feature is on,
     * [settled] goes false until the library is reloaded and the next merged emission arrives.
     */
    fun release() {
        _apps.value = launcher.apps.value
        if (romsOnNow) _settled.value = false
    }

    override fun launch(key: AppKey): Boolean =
        if (key.isRom) roms().launch(key) else launcher.launch(key)

    override fun openAppInfo(key: AppKey) {
        if (!key.isRom) launcher.openAppInfo(key)
    }

    override fun requestUninstall(key: AppKey) {
        if (!key.isRom) launcher.requestUninstall(key)
    }
}
