package app.metro.launcher.core

enum class SnapSupport { NONE, HALF, TWO_THIRDS }

/**
 * The key to start as the split's main: [main] itself, or the launcher entry of the emulator that runs it for a ROM.
 * A ROM's own key is never returned: the split starts its main with a plain launcher intent three times, and sending a
 * ROM intent to its running emulator would swap the game. Null when a ROM's emulator has no launcher entry in [apps].
 */
fun snapMainKey(main: AppKey, apps: List<AppEntry>): AppKey? {
    val entry = apps.firstOrNull { it.key == main } ?: return if (main.isRom) null else main
    val rom = entry.rom ?: return main
    return apps.firstOrNull { it.rom == null && !it.key.isRom && it.runPackage == rom.emulatorPackage }?.key
}

/**
 * Resolves the previous foreground app entry from [apps] and [recents]: if [foregroundPackage] is known, prefers a
 * matching [runningRomKey], then the most recent entry with `runPackage == foregroundPackage`, then any non-ROM entry
 * for [foregroundPackage]; otherwise falls back to the newest entry in [recents].
 */
fun resolvePreviousAppEntry(
    apps: List<AppEntry>,
    recents: List<AppKey>,
    foregroundPackage: String?,
    runningRomKey: AppKey?,
): AppEntry? {
    val key = if (foregroundPackage == null) {
        recents.firstOrNull { k -> apps.any { it.key == k } }
    } else {
        runningRomKey?.takeIf { k -> apps.any { it.key == k } }
            ?: recents.firstOrNull { k -> apps.any { it.key == k && it.runPackage == foregroundPackage } }
            ?: apps.firstOrNull { it.rom == null && it.runPackage == foregroundPackage }?.key
    }
    return key?.let { k -> apps.firstOrNull { it.key == k } }
}

interface SnapController {
    val support: SnapSupport
    /**
     * Resizable, non-hidden, pins first, without [excludePackage] (the caller's main app); null leaves out the
     * default main app (the one [snap] pairs with when its main is null).
     */
    suspend fun candidates(excludePackage: String?): List<AppEntry>
    /** [main] null = the current foreground app. */
    suspend fun snap(side: AppKey, main: AppKey?): Boolean

    /** The permanent feature-off state: Snap is unavailable. */
    object Off : SnapController {
        override val support get() = SnapSupport.NONE
        override suspend fun candidates(excludePackage: String?): List<AppEntry> = emptyList()
        override suspend fun snap(side: AppKey, main: AppKey?): Boolean = false
    }
}
