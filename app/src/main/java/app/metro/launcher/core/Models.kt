package app.metro.launcher.core

import app.metro.core.ui.TileTextColor

typealias AppKey = app.metro.core.model.AppKey
typealias RomRef = app.metro.core.model.RomRef
typealias AppEntry = app.metro.core.model.AppEntry
typealias TileArt = app.metro.core.model.TileArt
typealias SystemStatus = app.metro.core.model.SystemStatus
typealias MetroNotification = app.metro.core.model.MetroNotification
typealias StorageInfo = app.metro.core.model.StorageInfo
typealias UiSound = app.metro.core.model.UiSound
typealias Capture = app.metro.core.model.Capture
typealias NowPlaying = app.metro.core.model.NowPlaying

const val ROM_KEY_PREFIX = app.metro.core.model.ROM_KEY_PREFIX

val AppKey.isRom: Boolean get() = value.startsWith(ROM_KEY_PREFIX)

val AppEntry.statsId: String get() = if (rom != null) key.value else packageName

val AppEntry.runPackage: String get() = rom?.emulatorPackage ?: packageName

enum class PerfMode(val raw: Int) { STANDARD(0), PERFORMANCE(1), HIGH(2) }

enum class PerfSupport { NONE, DIRECT }

enum class FanMode(val raw: Int) { OFF(0), QUIET(1), SMART(4), SPORT(5) }

enum class InGameMode { WARM, DEEP }

/**
 * Only fields the user (or a migration) has explicitly set are stored; an absent field reads as the default below,
 * so a changed default reaches existing installs.
 */
data class LauncherPrefs(
    val accentArgb: Int = 0xFF0063B1.toInt(),
    val tileTextColor: TileTextColor = TileTextColor.AUTO,
    val soundsOn: Boolean = true,
    val hasBackground: Boolean = false,
    val backgroundDim: Float = 0.3f,
    val tileAlpha: Float = 0.72f,
    val setupDone: Boolean = false,
    val backgroundVersion: Int = 0,
    /** [Feature.key]s switched off; an absent key is On. */
    val featuresOff: Set<String> = emptySet(),
    /** Pure black background: wins over the photo and the backdrop. */
    val oled: Boolean = true,
    /** Index into [BackdropStore]; -1 = none. */
    val backdrop: Int = 0,
    val profileName: String = "Player",
    /** Bumped on every change to [ProfileStore.pictureFile]. */
    val profilePictureVersion: Int = 0,
    /** DEEP: WARM fails the in-game RAM gate on the RP6 (docs/PERF.md, Results). */
    val inGameMode: InGameMode = InGameMode.DEEP,
    val internalTools: Boolean = false,
    val keyOverlay: Boolean = false,
    val guideTrigger: GuideTrigger? = null,
    val switcherTrigger: SwitcherTrigger? = null,
    val doubleHomeOpensSwitcher: Boolean = true,
    val autoOpenOnController: Boolean = false,
    val storeApps: Set<String> = emptySet(),
)
