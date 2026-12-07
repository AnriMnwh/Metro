package app.metro.launcher.guide

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import app.metro.launcher.RealAppGraph
import app.metro.launcher.core.BURN_IN_IDLE_MS
import app.metro.launcher.core.Feature
import app.metro.launcher.core.ForegroundSession
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.isOn
import app.metro.launcher.ui.guide.InGameActions
import app.metro.launcher.ui.guide.InGameGuide
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.MetroTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Uptime stamps of the press that opened the overlay, for the internal-tools latency log. */
internal class OpenTiming(val pressDownMs: Long, val longPressFiredMs: Long)

/**
 * The in-game Guide window: a full-screen accessibility overlay above the game, created on open and removed on close
 * (no exit animation), so it holds no window, views or composition while closed. It never keeps the screen on and
 * never asks for a refresh rate. While open it hides the system bars through its own insets controller (the game
 * keeps its size), closes on screen-off (it would otherwise sit above the lock screen) and, with burn-in protection
 * on, after [BURN_IN_IDLE_MS] without a key or touch. Main thread only.
 */
internal class GuideOverlay(
    private val service: AccessibilityService,
    private val graph: RealAppGraph,
    private val scope: CoroutineScope,
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val power = service.getSystemService(PowerManager::class.java)
    private val keyguard = service.getSystemService(KeyguardManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val idleClose = Runnable { close() }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = close()
    }

    private var root: OverlayRoot? = null
    private var loads: Job? = null

    // Read by the composition; reset on every open.
    private val session = mutableStateOf<ForegroundSession?>(null)
    private val usageAccess = mutableStateOf(false)
    private val canClose = mutableStateOf(false)

    val isOpen: Boolean get() = root != null

    /** The app in front when the overlay opened; null until loaded, without usage access, or when unknown. */
    val currentSession: ForegroundSession? get() = session.value

    fun open(actions: InGameActions, timing: OpenTiming?) {
        if (root != null) return
        // Never above the lock screen or on a dark screen (checked again here, not only when the hold started).
        if (!power.isInteractive || keyguard.isKeyguardLocked) return
        val access = graph.usage.hasAccess
        session.value = null
        canClose.value = false
        usageAccess.value = access

        val owner = OverlayOwner()
        val content = ComposeView(service).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent { OverlayContent(graph, graph.prefs.collectAsState(), session, usageAccess, canClose, actions) }
        }
        val view = OverlayRoot(service, owner, content, onInput = ::resetIdle, onFirstDraw = { logOpen(timing) })
        view.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        windowManager.addView(view, windowParams())
        root = view
        // The view root exists once addView returns, so the controller is the window's own.
        view.windowInsetsController?.run {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
        service.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        graph.power.setOverlayVisible(true)
        resetIdle()

        if (access) {
            loads = scope.launch {
                launch {
                    session.value = graph.usage.foregroundSession()?.let { s ->
                        // An emulator in front shows the game it runs: the log's title names the ROM, not the emulator.
                        graph.roms.running(s.packageName)?.let { s.copy(label = it.title) } ?: s
                    }
                }
                launch { canClose.value = graph.guide.canCloseApps() }
            }
        }
    }

    /** Removes the window at once. Safe from the overlay's own input callbacks: the removal itself is deferred. */
    fun close() {
        val view = root ?: return
        root = null
        handler.removeCallbacks(idleClose)
        loads?.cancel()
        loads = null
        service.unregisterReceiver(screenOff)
        windowManager.removeView(view)
        graph.power.setOverlayVisible(false)
    }

    private fun resetIdle() {
        handler.removeCallbacks(idleClose)
        if (root != null && graph.prefs.value?.isOn(Feature.ANTI_BURN_IN) != false) {
            handler.postDelayed(idleClose, BURN_IN_IDLE_MS)
        }
    }

    private fun logOpen(timing: OpenTiming?) {
        if (timing == null || graph.prefs.value?.internalTools != true) return
        val now = SystemClock.uptimeMillis()
        Log.i(PERF_TAG, "guide_open_ms=${now - timing.longPressFiredMs}")
        Log.i(PERF_TAG, "guide_press_to_frame_ms=${now - timing.pressDownMs}")
    }

    private fun windowParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // Focusable (no FLAG_NOT_FOCUSABLE), so the D-pad, B and Back reach the Guide. No FLAG_KEEP_SCREEN_ON.
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        windowAnimations = 0
        title = "Metro Quick settings"
    }
}

/**
 * The overlay's root view: owns the view-tree owners' lifecycle, reports every key and touch for the idle close, and
 * reports the first draw for the open-latency log.
 */
private class OverlayRoot(
    context: Context,
    private val owner: OverlayOwner,
    private val content: ComposeView,
    private val onInput: () -> Unit,
    private val onFirstDraw: () -> Unit,
) : FrameLayout(context) {
    private var drawn = false

    init {
        owner.install(this)
    }

    // Before super: the root attaches before its children, so the composition starts with the lifecycle resumed.
    override fun onAttachedToWindow() {
        owner.attached()
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        owner.detached(content)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        onInput()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        onInput()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!drawn) {
            drawn = true
            post(onFirstDraw)
        }
    }
}

/** The locals [app.metro.launcher.MetroHost] provides, read the same way; nothing is drawn until prefs are known. */
@Composable
private fun OverlayContent(
    graph: RealAppGraph,
    prefs: State<LauncherPrefs?>,
    session: MutableState<ForegroundSession?>,
    usageAccess: MutableState<Boolean>,
    canClose: MutableState<Boolean>,
    actions: InGameActions,
) {
    val ready by remember { derivedStateOf { prefs.value != null } }
    if (!ready) return
    val accentArgb by remember { derivedStateOf { prefs.value?.accentArgb ?: LauncherPrefs().accentArgb } }
    val oled by remember { derivedStateOf { prefs.value?.oled ?: LauncherPrefs().oled } }
    val tileAlpha by remember { derivedStateOf { if (oled) 1f else prefs.value?.tileAlpha ?: 1f } }
    MetroTheme(accent = Color(accentArgb)) {
        CompositionLocalProvider(
            LocalAppGraph provides graph,
            LocalOled provides oled,
            LocalTileAlpha provides tileAlpha,
        ) {
            InGameGuide(session.value, usageAccess.value, canClose.value, actions)
        }
    }
}

private const val PERF_TAG = "MetroPerf"
