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
import app.metro.launcher.MetroApp
import app.metro.launcher.RealAppGraph
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.BURN_IN_IDLE_MS
import app.metro.launcher.core.Feature
import app.metro.launcher.core.ForegroundSession
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.RecentAppRecord
import app.metro.launcher.core.RunningRom
import app.metro.launcher.core.SwitcherCard
import app.metro.launcher.core.buildSwitcherCards
import app.metro.launcher.core.isOn
import app.metro.launcher.system.snap.isSnapSupported
import app.metro.launcher.ui.guide.InGameActions
import app.metro.launcher.ui.guide.InGameGuide
import app.metro.launcher.ui.switcher.HeroDeckSwitcher
import app.metro.launcher.ui.switcher.SwitcherActions
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.MetroTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Which UI the single in-game accessibility overlay window currently displays. */
internal enum class OverlayMode { GUIDE, SWITCHER }

/** Uptime stamps of the press that opened the overlay, for the internal-tools latency log. */
internal class OpenTiming(val pressDownMs: Long, val longPressFiredMs: Long)

/**
 * The in-game overlay window (Quick settings Guide or Hero Deck App switcher): a full-screen accessibility overlay
 * above the game, created on open and removed on close (no exit animation), so it holds no window, views or
 * composition while closed. It never keeps the screen on and never asks for a refresh rate. While open it hides the
 * system bars through its own insets controller (the game keeps its size), closes on screen-off (it would otherwise sit
 * above the lock screen) and, with burn-in protection on, after [BURN_IN_IDLE_MS] without a key or touch. Main thread
 * only.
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
    private var sessionDeferred: Deferred<ForegroundSession?>? = null
    private var switcherLoad: Job? = null

    // Read by the composition; reset on every open.
    private val overlayMode = mutableStateOf(OverlayMode.GUIDE)
    private val session = mutableStateOf<ForegroundSession?>(null)
    private val usageAccess = mutableStateOf(false)
    private val canClose = mutableStateOf(false)
    private val usageRecents = mutableStateOf<List<RecentAppRecord>>(emptyList())
    private val runningRoms = mutableStateOf<Map<String, RunningRom>>(emptyMap())
    private val switcherLoading = mutableStateOf(true)
    private val removedCardIds = mutableStateOf<Set<String>>(emptySet())
    private val removedPackages = mutableStateOf<Set<String>>(emptySet())
    private val lockedKeys = mutableStateOf<Set<AppKey>>(emptySet())
    private val lockedPackages = mutableStateOf<Set<String>>(emptySet())
    private val locksLoaded = mutableStateOf(false)

    val isOpen: Boolean get() = root != null
    val mode: OverlayMode get() = overlayMode.value
    val locksReady: Boolean get() = locksLoaded.value

    /** The app in front when the overlay opened; null until loaded, without usage access, or when unknown. */
    val currentSession: ForegroundSession? get() = session.value

    /** True when [card] belongs to a biometric-locked app (or lock state is not loaded yet — fail closed). */
    fun isLocked(card: SwitcherCard): Boolean {
        if (!locksLoaded.value) return true
        return (card.entry?.key != null && card.entry.key in lockedKeys.value) ||
            (card.packageName.isNotEmpty() && card.packageName in lockedPackages.value)
    }

    fun open(
        initialMode: OverlayMode,
        guideActions: InGameActions,
        switcherActions: SwitcherActions,
        timing: OpenTiming?,
    ) {
        if (root != null) {
            setMode(initialMode)
            return
        }
        // Never above the lock screen or on a dark screen (checked again here, not only when the hold started).
        if (!power.isInteractive || keyguard.isKeyguardLocked) return
        val access = graph.usage.hasAccess
        overlayMode.value = initialMode
        session.value = null
        canClose.value = false
        usageAccess.value = access
        usageRecents.value = emptyList()
        runningRoms.value = emptyMap()
        removedCardIds.value = emptySet()
        removedPackages.value = emptySet()
        // Seed biometric locks synchronously when already in memory so frame 0 never flashes locked apps.
        val readyLocks = (service.application as? MetroApp)?.lockedSnapshotIfReady()
        if (readyLocks != null) {
            lockedKeys.value = readyLocks.first
            lockedPackages.value = readyLocks.second
            locksLoaded.value = true
        } else {
            lockedKeys.value = emptySet()
            lockedPackages.value = emptySet()
            locksLoaded.value = false
        }
        switcherLoading.value = true

        val owner = OverlayOwner()
        val content = ComposeView(service).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                OverlayContent(
                    graph = graph,
                    selfPackage = service.packageName,
                    snapSupported = isSnapSupported(service),
                    prefs = graph.prefs.collectAsState(),
                    mode = overlayMode,
                    session = session,
                    usageAccess = usageAccess,
                    canClose = canClose,
                    usageRecents = usageRecents,
                    runningRoms = runningRoms,
                    switcherLoading = switcherLoading,
                    removedCardIds = removedCardIds,
                    removedPackages = removedPackages,
                    lockedKeys = lockedKeys,
                    lockedPackages = lockedPackages,
                    locksLoaded = locksLoaded,
                    guideActions = guideActions,
                    switcherActions = switcherActions,
                )
            }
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

        sessionDeferred = if (access) {
            scope.async {
                val fg = graph.usage.foregroundSession()
                val rom = fg?.let { graph.roms.running(it.packageName) }
                if (fg != null && rom != null) {
                    runningRoms.value = runningRoms.value + (fg.packageName to rom)
                }
                val resolved = if (fg != null && rom != null) fg.copy(label = rom.title) else fg
                session.value = resolved
                resolved
            }
        } else {
            null
        }

        loads = scope.launch {
            launch { canClose.value = graph.guide.canCloseApps() }
            sessionDeferred?.await()
        }
        if (initialMode == OverlayMode.SWITCHER) loadSwitcherData()
    }

    /** Switches between Guide and Hero Deck Switcher inside the already-attached overlay window. */
    fun setMode(next: OverlayMode) {
        if (root == null || overlayMode.value == next) return
        overlayMode.value = next
        resetIdle()
        if (next == OverlayMode.SWITCHER) loadSwitcherData()
    }

    /** Removes a force-closed card and its package from the live switcher immediately. */
    fun markCardRemoved(id: String, packageName: String) {
        removedCardIds.value = removedCardIds.value + id
        if (packageName.isNotBlank()) {
            removedPackages.value = removedPackages.value + packageName
            runningRoms.value = runningRoms.value - packageName
        }
    }

    private fun loadSwitcherData() {
        if (switcherLoad?.isActive == true) return
        switcherLoading.value = true
        switcherLoad = scope.launch {
            // Load lock state immediately and independently of sessionDeferred so we never block or fail open.
            if (!locksLoaded.value) {
                launch {
                    try {
                        val app = service.application as? MetroApp
                        if (app != null) {
                            val (lKeys, lPkgs) = app.lockedSnapshot()
                            lockedKeys.value = lKeys
                            lockedPackages.value = lPkgs
                            locksLoaded.value = true
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Fail closed: keep locksLoaded = false if reading persisted locks fails.
                        Log.w(PERF_TAG, "Failed to read locked apps", e)
                    }
                }
            }
            val appsSettledJob = async { withTimeoutOrNull(1_500L) { graph.apps.settled.first { it } } }
            val recentsJob = async {
                if (usageAccess.value) {
                    // Request extra headroom so hidden/locked/removed apps don't shrink the visible deck.
                    graph.usage.recentForegroundApps(excludingPackage = service.packageName, limit = 24)
                } else {
                    emptyList()
                }
            }

            val fg = sessionDeferred?.await()
            appsSettledJob.await()
            val recents = recentsJob.await()

            val romsFound = LinkedHashMap<String, RunningRom>()
            val packages = buildSet {
                fg?.packageName?.let(::add)
                recents.forEach { add(it.packageName) }
            }
            for (pkg in packages) {
                if (pkg !in removedPackages.value && pkg !in runningRoms.value) {
                    graph.roms.running(pkg)?.let { romsFound[pkg] = it }
                }
            }
            usageRecents.value = recents
            if (romsFound.isNotEmpty()) {
                // Merge on write so concurrent updates from loads are never clobbered.
                runningRoms.value = (runningRoms.value + romsFound) - removedPackages.value
            }
            switcherLoading.value = false
        }
    }

    /** Removes the window at once. Safe from the overlay's own input callbacks: the removal itself is deferred. */
    fun close() {
        val view = root ?: return
        root = null
        handler.removeCallbacks(idleClose)
        loads?.cancel()
        loads = null
        sessionDeferred?.cancel()
        sessionDeferred = null
        switcherLoad?.cancel()
        switcherLoad = null
        runCatching { service.unregisterReceiver(screenOff) }
        runCatching { windowManager.removeView(view) }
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
        // Focusable (no FLAG_NOT_FOCUSABLE), so the D-pad, B and Back reach the overlay. No FLAG_KEEP_SCREEN_ON.
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        windowAnimations = 0
        title = "Metro Overlay"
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
    selfPackage: String,
    snapSupported: Boolean,
    prefs: State<LauncherPrefs?>,
    mode: MutableState<OverlayMode>,
    session: MutableState<ForegroundSession?>,
    usageAccess: MutableState<Boolean>,
    canClose: MutableState<Boolean>,
    usageRecents: MutableState<List<RecentAppRecord>>,
    runningRoms: MutableState<Map<String, RunningRom>>,
    switcherLoading: MutableState<Boolean>,
    removedCardIds: MutableState<Set<String>>,
    removedPackages: MutableState<Set<String>>,
    lockedKeys: MutableState<Set<AppKey>>,
    lockedPackages: MutableState<Set<String>>,
    locksLoaded: MutableState<Boolean>,
    guideActions: InGameActions,
    switcherActions: SwitcherActions,
) {
    val ready by remember { derivedStateOf { prefs.value != null } }
    if (!ready) return
    val accentArgb by remember { derivedStateOf { prefs.value?.accentArgb ?: LauncherPrefs().accentArgb } }
    val tileTextColor by remember { derivedStateOf { prefs.value?.tileTextColor ?: LauncherPrefs().tileTextColor } }
    val oled by remember { derivedStateOf { prefs.value?.oled ?: LauncherPrefs().oled } }
    val tileAlpha by remember { derivedStateOf { if (oled) 1f else prefs.value?.tileAlpha ?: 1f } }
    val snapEnabled by remember { derivedStateOf { snapSupported && prefs.value?.isOn(Feature.SNAP) == true } }
    MetroTheme(accent = Color(accentArgb)) {
        CompositionLocalProvider(
            LocalAppGraph provides graph,
            LocalOled provides oled,
            LocalTileAlpha provides tileAlpha,
            LocalTileTextColor provides tileTextColor,
        ) {
            when (mode.value) {
                OverlayMode.GUIDE -> InGameGuide(session.value, usageAccess.value, canClose.value, guideActions)
                OverlayMode.SWITCHER -> {
                    val apps by graph.apps.apps.collectAsState()
                    val libRecents by graph.library.recents.collectAsState(emptyList())
                    val hidden by graph.library.hidden.collectAsState(emptySet())
                    val locksReady = locksLoaded.value
                    val cards = remember(
                        locksReady, apps, usageRecents.value, libRecents, session.value, runningRoms.value,
                        hidden, removedCardIds.value, removedPackages.value, lockedKeys.value, lockedPackages.value,
                    ) {
                        if (!locksReady) {
                            emptyList()
                        } else {
                            buildSwitcherCards(
                                apps = apps,
                                usageRecents = usageRecents.value,
                                libraryRecents = libRecents,
                                activeSession = session.value,
                                runningRoms = runningRoms.value,
                                hidden = hidden,
                                excludedPackages = setOf(selfPackage),
                                removedIds = removedCardIds.value,
                                removedPackages = removedPackages.value,
                                lockedKeys = lockedKeys.value,
                                lockedPackages = lockedPackages.value,
                                hideLockedNonActive = true,
                            )
                        }
                    }
                    HeroDeckSwitcher(
                        visible = true,
                        inGame = true,
                        cards = cards,
                        loading = !locksReady || (switcherLoading.value && cards.isEmpty()),
                        hasUsageAccess = usageAccess.value,
                        canCloseApps = canClose.value,
                        snapEnabled = snapEnabled,
                        actions = switcherActions,
                        returnFocus = false,
                    )
                }
            }
        }
    }
}

private const val PERF_TAG = "MetroPerf"
