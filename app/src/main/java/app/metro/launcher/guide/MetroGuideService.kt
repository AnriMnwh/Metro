package app.metro.launcher.guide

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.SparseBooleanArray
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import app.metro.launcher.MainActivity
import app.metro.launcher.MetroApp
import app.metro.launcher.RealAppGraph
import app.metro.launcher.core.Feature
import app.metro.launcher.core.GUIDE_LONG_PRESS_MS
import app.metro.launcher.core.GuideHold
import app.metro.launcher.core.HoldOut
import app.metro.launcher.core.effectiveGuideTrigger
import app.metro.launcher.core.isOn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.FileDescriptor
import java.io.PrintWriter

/**
 * Feature [Feature.IN_GAME_GUIDE]: holding the configured controller button(s) on a real pad over a game opens the
 * Guide in an overlay, and (when enabled on non-RP6 devices) optionally opens Metro when a controller connects.
 * The service only observes keys: [onKeyEvent] returns false for every key, so the game still gets the buttons, and
 * Home is left to the system. It asks for no accessibility events and reads no window content.
 */
class MetroGuideService : AccessibilityService() {
    private var graph: RealAppGraph? = null
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val inputManager by lazy { getSystemService(InputManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private val hold = GuideHold()
    private val longPress = Runnable { onLongPress() }

    /** deviceId → real gamepad. Device ids are never reused, so entries never go stale. Main thread only. */
    private val pads = SparseBooleanArray()
    private var controllerListenerRegistered = false
    private var controllerWatchJob: Job? = null

    private val controllerListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            val g = graph ?: return
            if (g.isRp6 || g.prefs.value?.autoOpenOnController != true) return
            if (!canShow() || g.guide.launcherResumed) return
            val device = InputDevice.getDevice(deviceId) ?: return
            if (!device.isVirtual && device.supportsSource(InputDevice.SOURCE_GAMEPAD)) {
                runCatching {
                    startActivity(
                        Intent(this@MetroGuideService, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                    )
                }
            }
        }

        override fun onInputDeviceRemoved(deviceId: Int) = Unit
        override fun onInputDeviceChanged(deviceId: Int) = Unit
    }

    private val scopeLazy = lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val overlayLazy = lazy { GuideOverlay(this, graph!!, scopeLazy.value) }
    private val inGameLazy = lazy { InGameActionsImpl(this, overlayLazy.value, graph!!, scopeLazy.value).actions }
    private val overlay: GuideOverlay? get() = if (overlayLazy.isInitialized()) overlayLazy.value else null

    private var pressDownMs = -1L
    private val stats = FilterStats()

    override fun onServiceConnected() {
        activeService = this
        val g = (application as MetroApp).graph
        graph = g
        if (!g.isRp6) {
            controllerWatchJob?.cancel()
            controllerWatchJob = scopeLazy.value.launch {
                g.prefs.filterNotNull()
                    .map { it.autoOpenOnController }
                    .distinctUntilChanged()
                    .collect { setControllerListener(it) }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val graph = graph ?: return false
        val prefs = graph.prefs.value
        if (prefs?.internalTools == true) stats.key(SystemClock.uptimeMillis() - event.eventTime)
        if (prefs?.isOn(Feature.IN_GAME_GUIDE) != true) return false
        val triggerKeys = prefs.effectiveGuideTrigger(graph.isRp6).keys
        val inTrigger = event.keyCode in triggerKeys
        val down = event.action == KeyEvent.ACTION_DOWN
        // Only a trigger key DOWN can arm, so only it pays for the device, keyguard and power queries.
        val armable = inTrigger && down && event.repeatCount == 0
        val fromPad = inTrigger && isRealPad(event)
        val active = armable && fromPad && prefs.isOn(Feature.IN_GAME_GUIDE) && canShow()
        when (hold.onKey(event.keyCode, down, event.repeatCount, fromPad, active, triggerKeys)) {
            HoldOut.NONE -> Unit
            HoldOut.ARM -> {
                pressDownMs = event.downTime
                handler.removeCallbacks(longPress)
                handler.postAtTime(longPress, event.downTime + GUIDE_LONG_PRESS_MS)
            }
            HoldOut.DISARM -> handler.removeCallbacks(longPress)
        }
        return false
    }

    /** The screen is on and unlocked: never show the Guide above the lock screen. */
    private fun canShow(): Boolean = power.isInteractive && !keyguard.isKeyguardLocked

    /** A real gamepad: not the virtual keyboard (injected keys), not a virtual device, with SOURCE_GAMEPAD. */
    private fun isRealPad(event: KeyEvent): Boolean {
        val id = event.deviceId
        if (id == KeyCharacterMap.VIRTUAL_KEYBOARD) return false
        val cached = pads.indexOfKey(id)
        if (cached >= 0) return pads.valueAt(cached)
        val device = InputDevice.getDevice(id) ?: return false
        val real = !device.isVirtual && device.supportsSource(InputDevice.SOURCE_GAMEPAD)
        pads.put(id, real)
        return real
    }

    private fun onLongPress() {
        val graph = graph ?: return
        if (!hold.onTimer(graph.prefs.value?.isOn(Feature.IN_GAME_GUIDE) == true && canShow())) return
        stats.hold()
        val firedMs = SystemClock.uptimeMillis()
        val guide = graph.guide
        if (guide.launcherResumed) {
            overlay?.close()
            guide.requestLauncherGuide()
            return
        }
        val overlay = overlayLazy.value
        if (overlay.isOpen) overlay.close() else overlay.open(inGameLazy.value, OpenTiming(pressDownMs, firedMs))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        closeAll()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        closeAll()
        if (scopeLazy.isInitialized()) scopeLazy.value.cancel()
        super.onDestroy()
    }

    private fun setControllerListener(enabled: Boolean) {
        if (enabled == controllerListenerRegistered) return
        controllerListenerRegistered = enabled
        if (enabled) inputManager.registerInputDeviceListener(controllerListener, handler)
        else inputManager.unregisterInputDeviceListener(controllerListener)
    }

    private fun closeAll() {
        if (activeService === this) activeService = null
        controllerWatchJob?.cancel()
        controllerWatchJob = null
        setControllerListener(false)
        hold.reset()
        handler.removeCallbacks(longPress)
        overlay?.close()
    }

    /** `dumpsys activity service app.metro.launcher/.guide.MetroGuideService`; key stats need internal tools on. */
    override fun dump(fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        stats.dump(writer)
        writer.println("overlay_open=${overlay?.isOpen == true}")
    }

    companion object {
        @Volatile private var activeService: MetroGuideService? = null

        fun performGlobal(action: Int): Boolean = activeService?.performGlobalAction(action) == true
    }
}

/**
 * Key-filter counters for `dump()`. [key] runs on the main thread only while internal tools are on; [dump] runs on a
 * binder thread, hence the lock (uncontended on the key path).
 */
private class FilterStats {
    private val delays = java.util.concurrent.atomic.AtomicIntegerArray(SAMPLES)
    private val keysSeen = java.util.concurrent.atomic.AtomicLong(0L)
    private val guideHolds = java.util.concurrent.atomic.AtomicLong(0L)

    fun key(delayMs: Long) {
        val idx = (keysSeen.getAndIncrement() % SAMPLES).toInt()
        delays.set(idx, delayMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
    }

    fun hold() {
        guideHolds.incrementAndGet()
    }

    fun dump(writer: PrintWriter) {
        val seen = keysSeen.get()
        val consumed = guideHolds.get()
        val count = minOf(seen, SAMPLES.toLong()).toInt()
        val sorted = IntArray(count) { delays.get(it) }.apply { sort() }
        writer.println("keys_seen=$seen")
        writer.println("guide_holds=$consumed")
        if (sorted.isEmpty()) {
            writer.println("filter_delay_ms p50=- p99=- n=0")
        } else {
            writer.println("filter_delay_ms p50=${sorted.percentile(50)} p99=${sorted.percentile(99)} n=${sorted.size}")
        }
    }

    private fun IntArray.percentile(p: Int): Int = this[((size - 1) * p / 100)]

    private companion object {
        const val SAMPLES = 4096
    }
}
