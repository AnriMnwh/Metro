package app.metro.launcher.core

import kotlinx.coroutines.flow.SharedFlow

const val GUIDE_LONG_PRESS_MS = 800L

data class ForegroundSession(val packageName: String, val label: String, val sinceMs: Long /* wall clock */)

interface GuideService {
    /** Metro's service is listed in Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES. Read on each access. */
    val isEnabled: Boolean
    fun openSettings()
    val launcherResumed: Boolean
    fun setLauncherResumed(resumed: Boolean)          // MainActivity onResume/onPause
    val launcherRequests: SharedFlow<Unit>            // extraBufferCapacity 1, DROP_OLDEST
    fun requestLauncherGuide()
    val launcherSwitcherRequests: SharedFlow<Unit>    // extraBufferCapacity 1, DROP_OLDEST
    fun requestLauncherSwitcher()
    suspend fun canCloseApps(): Boolean               // PServer reachable
    suspend fun closeApp(packageName: String): Boolean // validated root force-stop; false if rejected or failed
}

enum class HoldOut { NONE, ARM, DISARM }

/**
 * The in-game Guide trigger: holding the configured controller button(s) on a real pad for [GUIDE_LONG_PRESS_MS].
 * It only observes: the key filter never consumes a key, so the game always gets the buttons too. The caller arms
 * or disarms the Handler timer and calls [onTimer] when it fires.
 */
class GuideHold {
    private val held = HashSet<Int>(4)
    private var armed = false
    private var activeKeys: Set<Int> = emptySet()

    /** [fromPad]: a real (non-virtual) gamepad device. [active]: the feature is on, the screen interactive and unlocked. */
    fun onKey(
        keyCode: Int,
        down: Boolean,
        repeatCount: Int,
        fromPad: Boolean,
        active: Boolean,
        triggerKeys: Set<Int> = GuideTrigger.M2.keys,
    ): HoldOut {
        if (triggerKeys != activeKeys) {
            held.clear()
            activeKeys = triggerKeys
            if (armed) {
                armed = false
                return HoldOut.DISARM
            }
        }
        if (keyCode !in triggerKeys || !fromPad) {
            // Any other key pressed while held/armed is a chord: the trigger is a modifier there, not the Guide.
            if (down) {
                held.clear()
                if (armed) {
                    armed = false
                    return HoldOut.DISARM
                }
            }
            return HoldOut.NONE
        }
        if (down) {
            if (repeatCount > 0) return HoldOut.NONE
            if (!active) {
                held.clear()
                if (!armed) return HoldOut.NONE
                armed = false
                return HoldOut.DISARM
            }
            held.add(keyCode)
            if (!armed && held.containsAll(triggerKeys)) {
                armed = true
                return HoldOut.ARM
            }
            return HoldOut.NONE
        }
        held.remove(keyCode)
        if (!armed) return HoldOut.NONE
        armed = false
        return HoldOut.DISARM
    }

    /** true → open (or toggle) the Guide. false for a stale timer, or when no longer [active] (e.g. locked since DOWN). */
    fun onTimer(active: Boolean): Boolean {
        if (!armed) return false
        armed = false
        held.clear()
        return active
    }

    fun reset() {
        held.clear()
        armed = false
    }
}

// android.view.KeyEvent constants kept literal so this file stays pure JVM.
const val ANDROID_KEYCODE_BUTTON_C = 98
const val ANDROID_KEYCODE_BUTTON_L1 = 102
const val ANDROID_KEYCODE_BUTTON_R1 = 103
const val ANDROID_KEYCODE_BUTTON_THUMBL = 106
const val ANDROID_KEYCODE_BUTTON_THUMBR = 107
const val ANDROID_KEYCODE_BUTTON_START = 108
const val ANDROID_KEYCODE_BUTTON_SELECT = 109
const val ANDROID_KEYCODE_BUTTON_MODE = 110

enum class GuideTrigger(val label: String, val keys: Set<Int>) {
    M2("M2", setOf(ANDROID_KEYCODE_BUTTON_C)),
    L3_R3("L3+R3", setOf(ANDROID_KEYCODE_BUTTON_THUMBL, ANDROID_KEYCODE_BUTTON_THUMBR)),
    SELECT_START("Sel+St", setOf(ANDROID_KEYCODE_BUTTON_SELECT, ANDROID_KEYCODE_BUTTON_START)),
    L1_R1_SELECT("L1+R1+Sel", setOf(ANDROID_KEYCODE_BUTTON_L1, ANDROID_KEYCODE_BUTTON_R1, ANDROID_KEYCODE_BUTTON_SELECT)),
    MODE("Mode", setOf(ANDROID_KEYCODE_BUTTON_MODE)),
}

fun LauncherPrefs.effectiveGuideTrigger(isRp6: Boolean): GuideTrigger {
    val chosen = guideTrigger
    if (chosen != null && (isRp6 || chosen != GuideTrigger.M2)) return chosen
    return if (isRp6) GuideTrigger.M2 else GuideTrigger.L3_R3
}

/**
 * Foreground app and session start from chronological events. The session survives PAUSED→RESUMED of the same id;
 * it ends at another id's RESUMED, SCREEN_OFF or SHUTDOWN. null if the last RESUMED id was later PAUSED without
 * resuming, or if the app in front is in [ignore].
 */
fun currentSession(events: List<UsageEvt>, ignore: Set<String>): OpenSession? {
    var open: OpenSession? = null
    var paused: OpenSession? = null
    for (e in events) {
        when (e.kind) {
            UsageKind.RESUMED -> {
                val resumedAgain = paused?.takeIf { it.id == e.id }
                paused = null
                open = when {
                    e.id in ignore -> null
                    resumedAgain != null -> resumedAgain
                    else -> OpenSession(e.id, e.atMs)
                }
            }
            UsageKind.PAUSED -> if (open?.id == e.id) {
                paused = open
                open = null
            }
            UsageKind.SCREEN_OFF, UsageKind.SHUTDOWN -> {
                open = null
                paused = null
            }
        }
    }
    return open
}
