package app.metro.launcher

import android.app.Application
import app.metro.core.system.DeviceProfileDetector
import app.metro.core.system.MetroExperienceMode
import app.metro.core.ui.TileTextColor
import app.metro.launcher.data.prefs.metroDataStore
import app.metro.launcher.system.MetroNotificationListener
import app.metro.launcher.unified.UnifiedModeStore
import app.metro.phone.PhoneGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MetroApp : Application() {
    init {
        System.setProperty("kotlinx.coroutines.scheduler.keep.alive.sec", WORKER_KEEP_ALIVE_S.toString())
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Handheld Dashboard graph (process-wide, lazy sub-graphs). */
    lateinit var graph: RealAppGraph
        private set

    /** Unified mode store & hardware/controller detector shared across Phone Start & Handheld modes. */
    lateinit var unifiedStore: UnifiedModeStore
        private set
    lateinit var deviceDetector: DeviceProfileDetector
        private set

    @Volatile
    var isPhoneGraphInitialized: Boolean = false
        private set

    private val phoneVisible = MutableStateFlow(false)
    private val _lockedPackagesMirror = MutableStateFlow<Set<String>>(emptySet())
    private val _unifiedVisible = MutableStateFlow(false)

    /** True whenever either Handheld Dashboard or Phone Start is in the foreground (keeps NotificationListener bound). */
    val unifiedVisible: StateFlow<Boolean> get() = _unifiedVisible

    /** Metro Phone Start graph wired to the single unified [MetroNotificationListener] (lazy until needed). */
    val phoneGraph: PhoneGraph by lazy {
        PhoneGraph(
            context = this,
            notificationHub = MetroNotificationListener.hub,
            notificationListenerClass = MetroNotificationListener::class.java,
        ).also { pg ->
            isPhoneGraphInitialized = true
            pg.setVisible(phoneVisible.value)
            appScope.launch { pg.lockedPackages.collect { _lockedPackagesMirror.value = it } }
            startAccentSync(pg)
        }
    }

    fun setPhoneVisible(visible: Boolean) {
        phoneVisible.value = visible
        if (isPhoneGraphInitialized) {
            phoneGraph.setVisible(visible)
        }
    }

    /**
     * Synchronous fast-path for callers that want persisted lock state on frame 0 when [phoneGraph] layouts are
     * already loaded; returns null if disk load has not finished yet.
     */
    fun lockedSnapshotIfReady(): Pair<Set<app.metro.launcher.core.AppKey>, Set<String>>? {
        if (!isPhoneGraphInitialized) return null
        val pg = phoneGraph
        if (!pg.layouts.loaded.value) return null
        val cover = pg.layouts.coverTiles.value
        val inner = pg.layouts.innerTiles.value
        return app.metro.phone.data.StartLayoutStore.lockedAppKeysFor(cover, inner) to
            app.metro.phone.data.StartLayoutStore.lockedPackagesFor(cover, inner)
    }

    /**
     * Reads the persisted biometric-locked app keys and packages. Ensures [phoneGraph] layout prefs have loaded when
     * invoked from a service-only process (e.g. the in-game App switcher) so locked apps can never be bypassed.
     */
    suspend fun lockedSnapshot(): Pair<Set<app.metro.launcher.core.AppKey>, Set<String>> {
        val pg = phoneGraph
        pg.layouts.loaded.first { it }
        val cover = pg.layouts.coverTiles.value
        val inner = pg.layouts.innerTiles.value
        return app.metro.phone.data.StartLayoutStore.lockedAppKeysFor(cover, inner) to
            app.metro.phone.data.StartLayoutStore.lockedPackagesFor(cover, inner)
    }

    override fun onCreate() {
        super.onCreate()
        unifiedStore = UnifiedModeStore(metroDataStore, appScope)
        deviceDetector = DeviceProfileDetector(this, appScope)
        val extraListenerWanted = unifiedStore.prefs
            .map { it.experienceMode != MetroExperienceMode.HANDHELD_ONLY || it.handheldLiveTilesEnabled }
            .distinctUntilChanged()
        graph = RealAppGraph(
            context = this,
            listenerVisibleOverride = _unifiedVisible,
            extraListenerWanted = extraListenerWanted,
            lockedPackages = _lockedPackagesMirror,
        )
        appScope.launch {
            combine(graph.power.visible, phoneVisible) { hh, ph -> hh || ph }.collect {
                _unifiedVisible.value = it
            }
        }
    }

    private val accentSyncMutex = Mutex()
    private var lastPhoneAccent: Int = 0
    private var lastHhAccent: Int = 0
    private var lastPhoneTileTextColor: TileTextColor = TileTextColor.AUTO
    private var lastHhTileTextColor: TileTextColor = TileTextColor.AUTO
    @Volatile
    private var accentSyncReady: Boolean = false

    /**
     * Keeps Accent Color synced automatically between Phone Start and Handheld Dashboard when `syncThemeAndWeather` is ON,
     * waiting for all three DataStores to settle and serializing writes through a Mutex so startup loads never
     * overwrite saved colors and rapid changes never ping-pong.
     */
    private fun startAccentSync(pg: PhoneGraph) {
        appScope.launch {
            unifiedStore.loaded.first { it }
            pg.settings.loaded.first { it }
            val initialHhPrefs = graph.prefs.filterNotNull().first()
            val initialHhAccent = initialHhPrefs.accentArgb
            val initialPhonePrefs = pg.settings.prefs.value
            val initialPhoneAccent = if (initialPhonePrefs.dynamicSystemAccent) {
                getColor(android.R.color.system_accent1_500)
            } else {
                initialPhonePrefs.accentArgb
            }

            accentSyncMutex.withLock {
                lastPhoneAccent = initialPhoneAccent
                lastHhAccent = initialHhAccent
                lastPhoneTileTextColor = initialPhonePrefs.tileTextColor
                lastHhTileTextColor = initialHhPrefs.tileTextColor
                // On cold start, if dynamic system accent changed while Metro was stopped, sync it to Handheld.
                if (unifiedStore.prefs.value.syncThemeAndWeather &&
                    initialPhonePrefs.dynamicSystemAccent &&
                    initialPhoneAccent != initialHhAccent
                ) {
                    lastHhAccent = initialPhoneAccent
                    graph.settings.update { it.copy(accentArgb = initialPhoneAccent) }
                }
                accentSyncReady = true
            }

            launch {
                pg.settings.prefs
                    .map { if (it.dynamicSystemAccent) getColor(android.R.color.system_accent1_500) else it.accentArgb }
                    .distinctUntilChanged()
                    .collect { phoneAccent ->
                        accentSyncMutex.withLock {
                            if (phoneAccent == lastPhoneAccent) return@withLock
                            lastPhoneAccent = phoneAccent
                            if (!unifiedStore.prefs.value.syncThemeAndWeather) return@withLock
                            if (lastHhAccent != phoneAccent) {
                                lastHhAccent = phoneAccent
                                graph.settings.update { it.copy(accentArgb = phoneAccent) }
                            }
                        }
                    }
            }

            launch {
                graph.prefs.filterNotNull().map { it.accentArgb }.distinctUntilChanged().collect { hhAccent ->
                    accentSyncMutex.withLock {
                        if (hhAccent == lastHhAccent) return@withLock
                        lastHhAccent = hhAccent
                        if (!unifiedStore.prefs.value.syncThemeAndWeather) return@withLock
                        if (lastPhoneAccent != hhAccent) {
                            lastPhoneAccent = hhAccent
                            pg.settings.update { it.copy(accentArgb = hhAccent, dynamicSystemAccent = false) }
                        }
                    }
                }
            }

            launch {
                pg.settings.prefs.map { it.tileTextColor }.distinctUntilChanged().collect { phoneColor ->
                    accentSyncMutex.withLock {
                        if (phoneColor == lastPhoneTileTextColor) return@withLock
                        lastPhoneTileTextColor = phoneColor
                        if (!unifiedStore.prefs.value.syncThemeAndWeather) return@withLock
                        if (lastHhTileTextColor != phoneColor) {
                            lastHhTileTextColor = phoneColor
                            graph.settings.update { it.copy(tileTextColor = phoneColor) }
                        }
                    }
                }
            }

            launch {
                graph.prefs.filterNotNull().map { it.tileTextColor }.distinctUntilChanged().collect { hhColor ->
                    accentSyncMutex.withLock {
                        if (hhColor == lastHhTileTextColor) return@withLock
                        lastHhTileTextColor = hhColor
                        if (!unifiedStore.prefs.value.syncThemeAndWeather) return@withLock
                        if (lastPhoneTileTextColor != hhColor) {
                            lastPhoneTileTextColor = hhColor
                            pg.settings.update { it.copy(tileTextColor = hhColor) }
                        }
                    }
                }
            }
        }
    }

    /** Re-syncs Handheld accent to the current system dynamic color on resume when wallpaper colors change. */
    fun refreshSystemAccentSync() {
        if (!isPhoneGraphInitialized || !accentSyncReady) return
        if (!unifiedStore.prefs.value.syncThemeAndWeather) return
        if (!phoneGraph.settings.prefs.value.dynamicSystemAccent) return
        val sysArgb = getColor(android.R.color.system_accent1_500)
        appScope.launch {
            accentSyncMutex.withLock {
                if (!unifiedStore.prefs.value.syncThemeAndWeather) return@withLock
                if (!phoneGraph.settings.prefs.value.dynamicSystemAccent) return@withLock
                lastPhoneAccent = sysArgb
                if (lastHhAccent != sysArgb || graph.prefs.value?.accentArgb != sysArgb) {
                    lastHhAccent = sysArgb
                    graph.settings.update { it.copy(accentArgb = sysArgb) }
                }
            }
        }
    }
}

private const val WORKER_KEEP_ALIVE_S = 86_400L
