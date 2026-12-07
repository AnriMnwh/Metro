package app.metro.launcher.unified

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.metro.core.system.MetroExperienceMode
import app.metro.phone.data.StartLayoutStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

data class HandheldWebBookmark(
    val title: String,
    val url: String,
)

data class UnifiedPrefs(
    val modeChosen: Boolean = false,
    val experienceMode: MetroExperienceMode = MetroExperienceMode.HYBRID_AUTO,
    /** When true (default), plugging in / pairing a controller on a phone switches straight into Handheld Dashboard. */
    val hybridInstantSwitch: Boolean = true,
    /** When true (default), Accent Color, Weather cities, and Master AI Kill-Switch stay synced across Phone & Handheld. */
    val syncThemeAndWeather: Boolean = true,
    // --- Handheld Live Tiles Settings ---
    val handheldLiveTilesEnabled: Boolean = true,
    val handheldLiveCadenceMs: Long = 6_200L,
    val handheldShowGameStatsFlip: Boolean = true,
    val handheldShowNotifFlip: Boolean = true,
    val handheldShowWeatherTile: Boolean = true,
    val handheldShowMusicTile: Boolean = true,
    val handheldShowClockBatteryTile: Boolean = true,
    val handheldShowCapturesTile: Boolean = true,
    val handheldShowPhoneSwitchTile: Boolean = true,
    val handheldQuietGamingMode: Boolean = false,
    val handheldWebBookmarksRaw: String = "",
) {
    fun webBookmarks(): List<HandheldWebBookmark> = handheldWebBookmarksRaw.lineSequence()
        .mapNotNull { line ->
            val parts = line.split('|', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val title = parts[0].trim().take(48)
            val safeUrl = StartLayoutStore.normalizeBookmarkUrl(parts[1].trim(), autoPrefixHttps = false)
            if (title.isEmpty() || safeUrl == null) null else HandheldWebBookmark(title, safeUrl)
        }
        .toList()

    fun withAddedBookmark(rawTitle: String, rawUrl: String): UnifiedPrefs? {
        val current = webBookmarks()
        if (current.size >= MAX_WEB_BOOKMARKS) return null
        val safeUrl = StartLayoutStore.normalizeBookmarkUrl(rawUrl, autoPrefixHttps = true) ?: return null
        if (current.any { it.url.equals(safeUrl, ignoreCase = true) }) return null
        val fallbackTitle = safeUrl
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .substringBefore('/')
        val cleanTitle = rawTitle
            .replace('|', ' ')
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
            .ifEmpty { fallbackTitle }
            .take(48)
        val updated = current + HandheldWebBookmark(cleanTitle, safeUrl)
        return copy(handheldWebBookmarksRaw = encodeWebBookmarks(updated))
    }

    fun withRemovedBookmark(url: String): UnifiedPrefs {
        val updated = webBookmarks().filterNot { it.url == url }
        return copy(handheldWebBookmarksRaw = encodeWebBookmarks(updated))
    }

    companion object {
        const val MAX_WEB_BOOKMARKS = 3

        fun encodeWebBookmarks(bookmarks: List<HandheldWebBookmark>): String =
            bookmarks.take(MAX_WEB_BOOKMARKS).joinToString("\n") { "${it.title}|${it.url}" }

        fun parseHexAccentOrNull(raw: String): Int? {
            val hex = raw.trim().removePrefix("#")
            if (hex.length != 6 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
            val rgb = hex.toIntOrNull(16) ?: return null
            return (0xFF shl 24) or rgb
        }
    }
}

class UnifiedModeStore(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) {
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val prefs: StateFlow<UnifiedPrefs> = store.data
        .map(::decode)
        .onEach { _loaded.value = true }
        .stateIn(scope, SharingStarted.Eagerly, UnifiedPrefs())

    suspend fun update(transform: (UnifiedPrefs) -> UnifiedPrefs) {
        store.edit { m ->
            val next = transform(decode(m))
            m[K_MODE_CHOSEN] = next.modeChosen
            m[K_EXPERIENCE_MODE] = next.experienceMode.name
            m[K_HYBRID_INSTANT] = next.hybridInstantSwitch
            m[K_SYNC_THEME] = next.syncThemeAndWeather
            m[K_HH_LIVE_ENABLED] = next.handheldLiveTilesEnabled
            m[K_HH_LIVE_CADENCE] = next.handheldLiveCadenceMs
            m[K_HH_GAME_STATS_FLIP] = next.handheldShowGameStatsFlip
            m[K_HH_NOTIF_FLIP] = next.handheldShowNotifFlip
            m[K_HH_WEATHER] = next.handheldShowWeatherTile
            m[K_HH_MUSIC] = next.handheldShowMusicTile
            m[K_HH_CLOCK_BATT] = next.handheldShowClockBatteryTile
            m[K_HH_CAPTURES] = next.handheldShowCapturesTile
            m[K_HH_PHONE_SWITCH] = next.handheldShowPhoneSwitchTile
            m[K_HH_QUIET_GAMING] = next.handheldQuietGamingMode
            m[K_HH_BOOKMARKS] = next.handheldWebBookmarksRaw
        }
    }

    private fun decode(p: Preferences): UnifiedPrefs {
        val d = UnifiedPrefs()
        return UnifiedPrefs(
            modeChosen = p[K_MODE_CHOSEN] ?: d.modeChosen,
            experienceMode = p[K_EXPERIENCE_MODE]?.let { runCatching { MetroExperienceMode.valueOf(it) }.getOrNull() } ?: d.experienceMode,
            hybridInstantSwitch = p[K_HYBRID_INSTANT] ?: d.hybridInstantSwitch,
            syncThemeAndWeather = p[K_SYNC_THEME] ?: d.syncThemeAndWeather,
            handheldLiveTilesEnabled = p[K_HH_LIVE_ENABLED] ?: d.handheldLiveTilesEnabled,
            handheldLiveCadenceMs = (p[K_HH_LIVE_CADENCE] ?: d.handheldLiveCadenceMs).coerceIn(0L, 20_000L),
            handheldShowGameStatsFlip = p[K_HH_GAME_STATS_FLIP] ?: d.handheldShowGameStatsFlip,
            handheldShowNotifFlip = p[K_HH_NOTIF_FLIP] ?: d.handheldShowNotifFlip,
            handheldShowWeatherTile = p[K_HH_WEATHER] ?: d.handheldShowWeatherTile,
            handheldShowMusicTile = p[K_HH_MUSIC] ?: d.handheldShowMusicTile,
            handheldShowClockBatteryTile = p[K_HH_CLOCK_BATT] ?: d.handheldShowClockBatteryTile,
            handheldShowCapturesTile = p[K_HH_CAPTURES] ?: d.handheldShowCapturesTile,
            handheldShowPhoneSwitchTile = p[K_HH_PHONE_SWITCH] ?: d.handheldShowPhoneSwitchTile,
            handheldQuietGamingMode = p[K_HH_QUIET_GAMING] ?: d.handheldQuietGamingMode,
            handheldWebBookmarksRaw = p[K_HH_BOOKMARKS] ?: d.handheldWebBookmarksRaw,
        )
    }

    private companion object {
        val K_MODE_CHOSEN = booleanPreferencesKey("unified_mode_chosen")
        val K_EXPERIENCE_MODE = stringPreferencesKey("unified_experience_mode")
        val K_HYBRID_INSTANT = booleanPreferencesKey("unified_hybrid_instant_switch")
        val K_SYNC_THEME = booleanPreferencesKey("unified_sync_theme_weather")
        val K_HH_LIVE_ENABLED = booleanPreferencesKey("unified_hh_live_enabled")
        val K_HH_LIVE_CADENCE = longPreferencesKey("unified_hh_live_cadence_ms")
        val K_HH_GAME_STATS_FLIP = booleanPreferencesKey("unified_hh_game_stats_flip")
        val K_HH_NOTIF_FLIP = booleanPreferencesKey("unified_hh_notif_flip")
        val K_HH_WEATHER = booleanPreferencesKey("unified_hh_weather_tile")
        val K_HH_MUSIC = booleanPreferencesKey("unified_hh_music_tile")
        val K_HH_CLOCK_BATT = booleanPreferencesKey("unified_hh_clock_batt_tile")
        val K_HH_CAPTURES = booleanPreferencesKey("unified_hh_captures_tile")
        val K_HH_PHONE_SWITCH = booleanPreferencesKey("unified_hh_phone_switch_tile")
        val K_HH_QUIET_GAMING = booleanPreferencesKey("unified_hh_quiet_gaming")
        val K_HH_BOOKMARKS = stringPreferencesKey("unified_hh_web_bookmarks")
    }
}
