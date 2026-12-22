package app.metro.launcher.core

import java.util.Locale

/** Hold duration before the in-game App switcher chord fires (snappier than the 800 ms Guide hold). */
const val SWITCHER_LONG_PRESS_MS = 500L

/** One recently resumed launchable package returned by [UsageSource.recentForegroundApps]. */
data class RecentAppRecord(
    val packageName: String,
    val lastUsedMs: Long,
    val label: String = "",
)

/**
 * One card in the Hero Deck App switcher.
 *
 * [id] uniquely identifies the slot (`entry.key.value` when matched to a launcher or ROM entry, else [packageName]).
 * [packageName] is always the underlying Android package (the emulator package for a ROM), so close/resume/snap can
 * address the running task directly.
 * [canClose] is false for system apps and for non-running ROMs from launch history (whose emulator package could be
 * running a different game).
 */
data class SwitcherCard(
    val id: String,
    val packageName: String,
    val label: String,
    val entry: AppEntry?,
    val isActive: Boolean,
    val lastUsedMs: Long,
    val activeSinceMs: Long?,
    val badge: String,
    val canClose: Boolean = packageName.isNotBlank() && entry?.isSystem != true,
    val isLocked: Boolean = false,
)

/**
 * Controller chord for opening the in-game App switcher overlay through [app.metro.launcher.guide.MetroGuideService].
 * Defaults to [SELECT_START], or the first non-conflicting chord if [GuideTrigger] already uses or overlaps it.
 */
enum class SwitcherTrigger(val label: String, val keys: Set<Int>) {
    SELECT_START("Sel+St", setOf(ANDROID_KEYCODE_BUTTON_SELECT, ANDROID_KEYCODE_BUTTON_START)),
    L1_R1("L1+R1", setOf(ANDROID_KEYCODE_BUTTON_L1, ANDROID_KEYCODE_BUTTON_R1)),
    L3_R3("L3+R3", setOf(ANDROID_KEYCODE_BUTTON_THUMBL, ANDROID_KEYCODE_BUTTON_THUMBR)),
    L1_R1_SELECT("L1+R1+Sel", setOf(ANDROID_KEYCODE_BUTTON_L1, ANDROID_KEYCODE_BUTTON_R1, ANDROID_KEYCODE_BUTTON_SELECT)),
    M2("M2", setOf(ANDROID_KEYCODE_BUTTON_C)),
    MODE("Mode", setOf(ANDROID_KEYCODE_BUTTON_MODE)),
    OFF("Off", emptySet()),
}

/** True when two non-empty trigger key sets are equal, or one is a subset of the other (so holding the larger fires both). */
fun triggersConflict(a: Set<Int>, b: Set<Int>): Boolean =
    a.isNotEmpty() && b.isNotEmpty() && (a.containsAll(b) || b.containsAll(a))

fun LauncherPrefs.effectiveSwitcherTrigger(isRp6: Boolean): SwitcherTrigger {
    val guideKeys = effectiveGuideTrigger(isRp6).keys
    val chosen = switcherTrigger
    if (chosen != null && (isRp6 || chosen != SwitcherTrigger.M2)) {
        if (chosen == SwitcherTrigger.OFF || !triggersConflict(guideKeys, chosen.keys)) return chosen
    }
    val fallbacks = listOf(
        SwitcherTrigger.SELECT_START,
        SwitcherTrigger.L1_R1,
        SwitcherTrigger.L3_R3,
        SwitcherTrigger.MODE,
    )
    return fallbacks.firstOrNull { !triggersConflict(guideKeys, it.keys) } ?: SwitcherTrigger.OFF
}

/**
 * Builds the ordered Hero Deck card list by merging:
 * 1. The live in-game [activeSession] (placed first with [SwitcherCard.isActive] = true),
 * 2. Recent foreground apps from [usageRecents] (newest first),
 * 3. Metro's own launch history [libraryRecents] (seamless fallback when Usage Access is off).
 *
 * Emulators present in [runningRoms] resolve to their running ROM entry so the Hero card shows the game's title and
 * SteamGridDB art instead of the emulator's icon.
 *
 * When [hideLockedNonActive] is true (in-game Accessibility overlay where BiometricPrompt cannot run), locked
 * non-active apps are excluded from the deck; when false (in-launcher), they stay listed with [SwitcherCard.isLocked]
 * so the launcher can redact their art and prompt biometric unlock on interaction.
 */
fun buildSwitcherCards(
    apps: List<AppEntry>,
    usageRecents: List<RecentAppRecord>,
    libraryRecents: List<AppKey>,
    activeSession: ForegroundSession? = null,
    runningRoms: Map<String, RunningRom> = emptyMap(),
    hidden: Set<AppKey> = emptySet(),
    excludedPackages: Set<String> = emptySet(),
    removedIds: Set<String> = emptySet(),
    removedPackages: Set<String> = emptySet(),
    lockedKeys: Set<AppKey> = emptySet(),
    lockedPackages: Set<String> = emptySet(),
    hideLockedNonActive: Boolean = false,
    maxItems: Int = DEFAULT_MAX_SWITCHER_CARDS,
): List<SwitcherCard> {
    if (maxItems <= 0) return emptyList()

    val byKey = apps.associateBy { it.key }
    val byPackage = LinkedHashMap<String, AppEntry>(apps.size)
    for (entry in apps) {
        if (entry.rom == null && entry.packageName.isNotEmpty() && entry.packageName !in byPackage) {
            byPackage[entry.packageName] = entry
        }
    }

    val out = ArrayList<SwitcherCard>(minOf(maxItems, 12))
    val seenIds = HashSet<String>()
    val seenPackages = HashSet<String>()

    fun isLocked(key: AppKey?, pkg: String): Boolean =
        (key != null && key in lockedKeys) || (pkg.isNotEmpty() && pkg in lockedPackages)

    fun addPackageRecord(pkg: String, fallbackLabel: String, isActive: Boolean, lastUsedMs: Long, activeSinceMs: Long?) {
        if (out.size >= maxItems) return
        if (pkg.isBlank() || pkg in excludedPackages || pkg in removedPackages || pkg in seenPackages) return

        val running = runningRoms[pkg]
        if (running != null) {
            val romEntry = byKey[running.key]
            val id = running.key.value
            // Mark the emulator package seen even if its running ROM is hidden/removed so the bare emulator does not leak.
            seenPackages += pkg
            if (id in removedIds || id in seenIds) return
            if (romEntry != null && romEntry.key in hidden) return
            val locked = isLocked(running.key, pkg)
            if (locked && hideLockedNonActive && !isActive) return
            val label = running.title.ifBlank { romEntry?.label ?: fallbackLabel.ifBlank { pkg } }
            val badge = switcherBadge(romEntry, isActive = isActive, forceRom = true)
            seenIds += id
            out += SwitcherCard(
                id = id,
                packageName = pkg,
                label = label,
                entry = romEntry,
                isActive = isActive,
                lastUsedMs = lastUsedMs,
                activeSinceMs = activeSinceMs,
                badge = badge,
                canClose = romEntry?.isSystem != true,
                isLocked = locked,
            )
            return
        }

        val entry = byPackage[pkg]
        if (entry != null && entry.key in hidden) {
            seenPackages += pkg
            return
        }
        val id = entry?.key?.value ?: pkg
        if (id in removedIds || id in seenIds) {
            seenPackages += pkg
            return
        }
        val locked = isLocked(entry?.key, pkg)
        if (locked && hideLockedNonActive && !isActive) {
            seenPackages += pkg
            return
        }
        val label = entry?.label?.ifBlank { null } ?: fallbackLabel.ifBlank { pkg }
        seenIds += id
        seenPackages += pkg
        out += SwitcherCard(
            id = id,
            packageName = pkg,
            label = label,
            entry = entry,
            isActive = isActive,
            lastUsedMs = lastUsedMs,
            activeSinceMs = activeSinceMs,
            badge = switcherBadge(entry, isActive = isActive),
            canClose = entry?.isSystem != true,
            isLocked = locked,
        )
    }

    // 1. Live in-game session always comes first.
    if (activeSession != null) {
        addPackageRecord(
            pkg = activeSession.packageName,
            fallbackLabel = activeSession.label,
            isActive = true,
            lastUsedMs = activeSession.sinceMs,
            activeSinceMs = activeSession.sinceMs,
        )
    }

    // 2. Recent foreground apps from UsageStatsManager (newest first).
    for (rec in usageRecents.sortedByDescending { it.lastUsedMs }) {
        if (out.size >= maxItems) break
        addPackageRecord(
            pkg = rec.packageName,
            fallbackLabel = rec.label,
            isActive = false,
            lastUsedMs = rec.lastUsedMs,
            activeSinceMs = null,
        )
    }

    // 3. Fallback / augmentation from Metro's recorded launch history.
    for (key in libraryRecents) {
        if (out.size >= maxItems) break
        if (key in hidden) continue
        val entry = byKey[key] ?: continue
        val pkg = entry.runPackage
        if (pkg in excludedPackages || pkg in removedPackages) continue
        val id = entry.key.value
        if (id in removedIds || id in seenIds) continue
        if (entry.rom == null && pkg in seenPackages) continue
        // Avoid duplicating an emulator that is already represented by its active/running ROM.
        val isRunningThisRom = entry.rom != null && runningRoms[pkg]?.key == entry.key
        if (isRunningThisRom && pkg in seenPackages) continue
        val locked = isLocked(entry.key, pkg)
        if (locked && hideLockedNonActive) continue
        seenIds += id
        if (entry.rom == null && pkg.isNotEmpty()) seenPackages += pkg
        // A non-running ROM from launch history must not offer "Close app" (it would force-stop a different game in that emulator).
        val closeable = pkg.isNotBlank() && !entry.isSystem && (entry.rom == null || isRunningThisRom)
        out += SwitcherCard(
            id = id,
            packageName = pkg,
            label = entry.label,
            entry = entry,
            isActive = false,
            lastUsedMs = 0L,
            activeSinceMs = null,
            badge = switcherBadge(entry, isActive = false),
            canClose = closeable,
            isLocked = locked,
        )
    }

    return out
}

internal fun switcherBadge(entry: AppEntry?, isActive: Boolean, forceRom: Boolean = false): String = when {
    isActive && (forceRom || entry?.rom != null || entry?.isGame == true) -> "PLAYING NOW"
    isActive -> "ACTIVE NOW"
    entry?.rom != null -> "${entry.rom!!.system.uppercase(Locale.ROOT)} ROM"
    forceRom -> "ROM"
    entry?.isGame == true -> "GAME"
    else -> "APP"
}

/** Uppercase Metro section-header timestamp for a non-active card: "JUST NOW", "18 MIN AGO", "2 H AGO", "3 D AGO". */
fun switcherRelativeTime(nowMs: Long, thenMs: Long): String {
    if (thenMs <= 0L) return "RECENT"
    val minutes = ((nowMs - thenMs).coerceAtLeast(0L)) / 60_000L
    return when {
        minutes < 1 -> "JUST NOW"
        minutes < 60 -> "$minutes MIN AGO"
        minutes < 60 * 24 -> "${minutes / 60} H AGO"
        else -> "${minutes / (60 * 24)} D AGO"
    }
}

/** Uppercase elapsed session duration for the active card: "PLAYING FOR 1 H 12 MIN". */
fun switcherPlaytime(elapsedMs: Long): String {
    val minutes = (elapsedMs.coerceAtLeast(0L) / 60_000L).toInt()
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "PLAYING FOR $m MIN"
        m == 0 -> "PLAYING FOR $h H"
        else -> "PLAYING FOR $h H $m MIN"
    }
}

private const val DEFAULT_MAX_SWITCHER_CARDS = 12
