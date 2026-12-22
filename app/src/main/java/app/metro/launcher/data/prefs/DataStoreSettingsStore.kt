package app.metro.launcher.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.metro.core.ui.TileTextColor
import app.metro.launcher.core.GuideTrigger
import app.metro.launcher.core.InGameMode
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.SettingsStore
import app.metro.launcher.core.SwitcherTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [update] stores only the fields the transform changed, so a field the user never touched stays absent and follows
 * the current default. Installs from before that rule stored every field; [migrate] repairs them once.
 */
class DataStoreSettingsStore(private val store: DataStore<Preferences>, scope: CoroutineScope) : SettingsStore {
    private val version = intPreferencesKey("prefs_version")
    private val accent = intPreferencesKey("accent")
    private val tileTextColorKey = stringPreferencesKey("tile_text_color")
    private val sounds = booleanPreferencesKey("sounds_on")
    private val hasBackground = booleanPreferencesKey("has_background")
    private val dim = floatPreferencesKey("background_dim")
    private val tileAlpha = floatPreferencesKey("tile_alpha")
    private val setupDone = booleanPreferencesKey("setup_done")
    private val backgroundVersion = intPreferencesKey("background_version")
    private val featuresOff = stringSetPreferencesKey("features_off")
    private val oled = booleanPreferencesKey("oled")
    private val backdrop = intPreferencesKey("backdrop")
    private val profileName = stringPreferencesKey("profile_name")
    private val profilePictureVersion = intPreferencesKey("profile_picture_version")
    private val inGameMode = stringPreferencesKey("in_game_mode")
    private val internalTools = booleanPreferencesKey("internal_tools")
    private val keyOverlay = booleanPreferencesKey("key_overlay")
    private val guideTriggerKey = stringPreferencesKey("guide_trigger")
    private val switcherTriggerKey = stringPreferencesKey("switcher_trigger")
    private val doubleHomeOpensSwitcherKey = booleanPreferencesKey("double_home_opens_switcher")
    private val autoOpenOnControllerKey = booleanPreferencesKey("auto_open_on_controller")
    private val storeAppsKey = stringSetPreferencesKey("store_apps")

    private val migration = Mutex()
    @Volatile private var migrated = false

    override val prefs: Flow<LauncherPrefs> = flow {
        ensureMigrated()
        emitAll(store.data.map(::read))
    }.distinctUntilChanged().shared(scope) // latest value replayed, see DataStoreLibraryStore

    override suspend fun update(transform: (LauncherPrefs) -> LauncherPrefs) {
        ensureMigrated()
        store.edit { p ->
            val old = read(p)
            val n = transform(old)
            fun <T> put(key: Preferences.Key<T>, before: T, after: T) {
                if (after != before) p[key] = after
            }
            put(accent, old.accentArgb, n.accentArgb)
            put(tileTextColorKey, old.tileTextColor.name, n.tileTextColor.name)
            put(sounds, old.soundsOn, n.soundsOn)
            put(hasBackground, old.hasBackground, n.hasBackground)
            put(dim, old.backgroundDim, n.backgroundDim.coerceIn(0f, 1f))
            put(tileAlpha, old.tileAlpha, n.tileAlpha.coerceIn(MIN_TILE_ALPHA, 1f))
            put(setupDone, old.setupDone, n.setupDone)
            put(backgroundVersion, old.backgroundVersion, n.backgroundVersion)
            put(featuresOff, old.featuresOff, n.featuresOff)
            put(oled, old.oled, n.oled)
            put(backdrop, old.backdrop, n.backdrop)
            put(profileName, old.profileName, n.profileName)
            put(profilePictureVersion, old.profilePictureVersion, n.profilePictureVersion)
            put(inGameMode, old.inGameMode.name, n.inGameMode.name)
            put(internalTools, old.internalTools, n.internalTools)
            put(keyOverlay, old.keyOverlay, n.keyOverlay)
            if (n.guideTrigger != old.guideTrigger) {
                val trigger = n.guideTrigger
                if (trigger == null) p.remove(guideTriggerKey) else p[guideTriggerKey] = trigger.name
            }
            if (n.switcherTrigger != old.switcherTrigger) {
                val trigger = n.switcherTrigger
                if (trigger == null) p.remove(switcherTriggerKey) else p[switcherTriggerKey] = trigger.name
            }
            put(doubleHomeOpensSwitcherKey, old.doubleHomeOpensSwitcher, n.doubleHomeOpensSwitcher)
            put(autoOpenOnControllerKey, old.autoOpenOnController, n.autoOpenOnController)
            put(storeAppsKey, old.storeApps, n.storeApps)
        }
    }

    private suspend fun ensureMigrated() {
        if (migrated) return
        migration.withLock {
            if (migrated) return
            if ((store.data.first()[version] ?: 0) < CURRENT_VERSION) store.edit(::migrate)
            migrated = true
        }
    }

    /**
     * Version 0 → 1. Every write used to store every field, so a stored value equal to the old default is
     * indistinguishable from "never touched" and is dropped to let the new default apply; any other value was a
     * user choice and stays. A user who had picked a photo keeps seeing it: OLED (now the default) is stored as off
     * for them, since it would hide the photo.
     */
    private fun migrate(p: MutablePreferences) {
        if ((p[version] ?: 0) >= CURRENT_VERSION) return
        if (p[tileAlpha] == OLD_TILE_ALPHA) p.remove(tileAlpha)
        if (p[dim] == OLD_DIM) p.remove(dim)
        if (p[hasBackground] == true && p[oled] == null) p[oled] = false
        p[version] = CURRENT_VERSION
    }

    private fun read(p: Preferences): LauncherPrefs {
        val d = DEFAULTS
        return LauncherPrefs(
            accentArgb = p[accent] ?: d.accentArgb,
            tileTextColor = p[tileTextColorKey]?.let { s -> TileTextColor.entries.firstOrNull { it.name == s } } ?: d.tileTextColor,
            soundsOn = p[sounds] ?: d.soundsOn,
            hasBackground = p[hasBackground] ?: d.hasBackground,
            backgroundDim = p[dim] ?: d.backgroundDim,
            tileAlpha = p[tileAlpha] ?: d.tileAlpha,
            setupDone = p[setupDone] ?: d.setupDone,
            backgroundVersion = p[backgroundVersion] ?: d.backgroundVersion,
            featuresOff = p[featuresOff] ?: d.featuresOff,
            oled = p[oled] ?: d.oled,
            backdrop = p[backdrop] ?: d.backdrop,
            profileName = p[profileName] ?: d.profileName,
            profilePictureVersion = p[profilePictureVersion] ?: d.profilePictureVersion,
            inGameMode = p[inGameMode]?.let { s -> InGameMode.entries.firstOrNull { it.name == s } } ?: d.inGameMode,
            internalTools = p[internalTools] ?: d.internalTools,
            keyOverlay = p[keyOverlay] ?: d.keyOverlay,
            guideTrigger = p[guideTriggerKey]?.let { s -> GuideTrigger.entries.firstOrNull { it.name == s } } ?: d.guideTrigger,
            switcherTrigger = p[switcherTriggerKey]?.let { s -> SwitcherTrigger.entries.firstOrNull { it.name == s } } ?: d.switcherTrigger,
            doubleHomeOpensSwitcher = p[doubleHomeOpensSwitcherKey] ?: d.doubleHomeOpensSwitcher,
            autoOpenOnController = p[autoOpenOnControllerKey] ?: d.autoOpenOnController,
            storeApps = p[storeAppsKey] ?: d.storeApps,
        )
    }

    private companion object {
        const val CURRENT_VERSION = 1
        const val MIN_TILE_ALPHA = 0.4f

        /** Phase-1 defaults, written to disk by every phase-1 update. */
        const val OLD_TILE_ALPHA = 1f
        const val OLD_DIM = 0.4f

        val DEFAULTS = LauncherPrefs()
    }
}
