package app.metro.launcher

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.SparseBooleanArray
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.DetectedDeviceForm
import app.metro.core.system.DeviceProfileDetector
import app.metro.core.system.MetroExperienceMode
import app.metro.launcher.core.AnalogTriggers
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.Feature
import app.metro.launcher.core.InGameMode
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.NavState
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.isOn
import app.metro.launcher.core.reduce
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.system.GpuWarmer
import app.metro.launcher.system.LauncherIcon
import app.metro.launcher.system.UiCoreAffinity
import app.metro.launcher.ui.LocalUiMemory
import app.metro.launcher.ui.MetroRoot
import app.metro.launcher.ui.UiMemory
import app.metro.launcher.ui.components.ArtTracker
import app.metro.launcher.ui.components.BurnInDimLayer
import app.metro.launcher.ui.components.BurnInState
import app.metro.launcher.ui.components.KeyDebugOverlay
import app.metro.launcher.ui.components.LaunchZoomState
import app.metro.launcher.ui.components.LocalArtTracker
import app.metro.launcher.ui.components.LocalBurnIn
import app.metro.launcher.ui.components.LocalLaunchZoom
import app.metro.launcher.ui.components.clearPackageIcons
import app.metro.launcher.ui.components.rememberBurnInState
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalTileAlpha
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.MetroTheme
import app.metro.launcher.unified.HandheldLiveHubKind
import app.metro.launcher.unified.HandheldLiveHubOverlay
import app.metro.launcher.unified.LocalUnifiedBridge
import app.metro.launcher.unified.UnifiedModeOnboardingScreen
import app.metro.launcher.unified.UnifiedModeStore
import app.metro.launcher.unified.UnifiedRuntimeBridge
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.MetroPhoneRoot
import app.metro.phone.PhoneGraph
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.system.InstalledWidgetCandidate
import app.metro.phone.system.ParsedLanPeer
import app.metro.phone.system.PhoneLanCloneServer
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class ActiveSurface { ONBOARDING, PHONE_START, HANDHELD_DASHBOARD }

/**
 * The unified Metro launcher activity. Hosts hardware-aware onboarding, Metro Phone Start,
 * and the Handheld Dashboard — switching seamlessly on controller attach/detach in Hybrid Mode
 * or on explicit user toggle.
 */
class MainActivity : ComponentActivity() {
    private val nav: NavModel by viewModels()
    private val metroApp: MetroApp get() = application as MetroApp
    private val graph: RealAppGraph get() = metroApp.graph
    private val phoneGraph: PhoneGraph get() = metroApp.phoneGraph
    private val unifiedStore: UnifiedModeStore get() = metroApp.unifiedStore
    private val deviceDetector: DeviceProfileDetector get() = metroApp.deviceDetector

    private var activeSurface: ActiveSurface = ActiveSurface.ONBOARDING
    private val activityStarted = MutableStateFlow(false)
    private var reportedFullyDrawn = false
    private var contentShown = false
    private val artTracker = ArtTracker()
    private var hiddenRelease: Job? = null
    private var dashboardReady = false
    private val onNextDashboardFrame = mutableListOf<() -> Unit>()
    private var gpuWarmer: GpuWarmer? = null

    /** Start of a return to Metro from another app (onRestart or the Home intent, whichever came first); -1 = none. */
    private var returnStartMs = -1L
    private var returnByHome = false

    /**
     * An activity Metro started for a result (pickers / widget bind) has not answered yet. DEEP is skipped meanwhile:
     * disposing the composition unregisters its `rememberLauncherForActivityResult` key and the result is dropped.
     */
    private var resultPending = false

    /** The live burn-in state while the handheld composition exists. */
    private var burnIn: BurnInState? = null

    /** Keys and the touch gesture whose DOWN woke a dimmed screen: they are consumed through their UP. */
    private val wakeKeys = SparseBooleanArray()
    private var wakeTouch = false
    private var wakeStick = false
    private val analogTriggers = AnalogTriggers()

    // --- Metro Phone Start activity-result & deep-link state ---
    private var pendingWidgetId: Int = -1
    private var pendingWidgetProviderStr: String? = null
    private var pendingWidgetLabel: String = "Widget"
    private var pendingWidgetMinHeightDp: Int = 120
    private var pendingWidgetPosture: ScreenPosture = ScreenPosture.COVER_OR_PHONE
    private var onWidgetFinished: (() -> Unit)? = null
    private val pendingDeepLinkClone = MutableStateFlow<ParsedLanPeer?>(null)
    private val pendingPinRequest = MutableStateFlow<LauncherApps.PinItemRequest?>(null)
    private val homePressEvent = MutableStateFlow(0 to false)
    private var desiredLightBarIcons: Boolean = true
    private var desiredShowWallpaper: Boolean = false
    private var pendingTileArtTarget: Pair<ScreenPosture, String>? = null
    private var pendingWallpaperPosture: ScreenPosture = ScreenPosture.COVER_OR_PHONE
    private val wallpaperAdjustEvent = MutableStateFlow<Pair<Int, ScreenPosture>?>(null)

    private val pickWallpaperLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = pendingWallpaperPosture
        if (uri != null) {
            lifecycleScope.launch {
                val ok = phoneGraph.settings.importWallpaper(uri, target)
                if (ok) {
                    wallpaperAdjustEvent.value = ((wallpaperAdjustEvent.value?.first ?: 0) + 1) to target
                } else {
                    toast("Could not load selected wallpaper.")
                }
            }
        }
    }

    private val pickTileImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = pendingTileArtTarget
        pendingTileArtTarget = null
        if (uri != null && target != null) {
            lifecycleScope.launch {
                val ok = phoneGraph.settings.importTileImage(target.second, uri)
                if (ok) {
                    phoneGraph.layouts.setTileImageVersion(target.first, target.second, clear = false)
                    toast("Custom tile photo applied.")
                } else {
                    toast("Could not load selected image.")
                }
            }
        }
    }

    private val exportJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val json = phoneGraph.layouts.exportBackupJson(phoneGraph.settings.exportPrefsJson())
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        true
                    }.getOrDefault(false)
                }
                toast(if (ok) "Metro Start full backup exported." else "Could not write backup file.")
            }
        }
    }

    private val importJsonLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val doImport = {
                lifecycleScope.launch {
                    val raw = withContext(Dispatchers.IO) { readUriTextCapped(uri, StartLayoutStore.MAX_JSON_BYTES) }
                    val ok = raw != null && phoneGraph.layouts.importBackupJson(
                        rawJson = raw,
                        onWidgetRemoved = { wid -> phoneGraph.widgets.deleteId(wid) },
                        onRestorePrefs = { pj -> phoneGraph.settings.applyPrefsJson(pj) },
                    )
                    toast(if (ok) "Metro Start backup & theme restored." else "Invalid or oversized backup file.")
                }
            }
            if (phoneGraph.hasAnyLockedTile.value) {
                phoneGraph.biometrics.authenticate(this, "Authenticate to overwrite locked layout", onSuccess = { doImport() })
            } else {
                doImport()
            }
        }
    }

    private val importAiModelLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                toast("Importing AI model...")
                val ok = phoneGraph.aiRuntime.importLocalTier2Model(uri)
                toast(if (ok) "On-device AI model imported and ready." else "Could not import model file.")
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (metroApp.isPhoneGraphInitialized) phoneGraph.refreshLiveSources(forceContacts = true)
    }

    private val multiPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (metroApp.isPhoneGraphInitialized) phoneGraph.refreshLiveSources(forceContacts = true)
    }

    private val bindWidgetLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val wid = pendingWidgetId
        val prov = pendingWidgetProviderStr
        if (res.resultCode == RESULT_OK && wid >= 0 && prov != null) {
            launchWidgetConfigureOrPin(wid, prov, pendingWidgetLabel, pendingWidgetMinHeightDp)
        } else {
            if (wid >= 0) phoneGraph.widgets.deleteId(wid)
            clearPendingWidget()
        }
    }

    private val configureWidgetLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val wid = pendingWidgetId
        val prov = pendingWidgetProviderStr
        if (res.resultCode == RESULT_OK && wid >= 0 && prov != null) {
            pinWidgetTile(wid, prov, pendingWidgetLabel, pendingWidgetMinHeightDp)
        } else {
            if (wid >= 0) phoneGraph.widgets.deleteId(wid)
            clearPendingWidget()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val darkBar = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = darkBar, navigationBarStyle = darkBar)
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        applySystemBarAppearance()

        if (savedInstanceState != null) {
            pendingWidgetId = savedInstanceState.getInt(KEY_WIDGET_ID, -1)
            pendingWidgetProviderStr = savedInstanceState.getString(KEY_WIDGET_PROVIDER)
            pendingWidgetLabel = savedInstanceState.getString(KEY_WIDGET_LABEL, "Widget")
            pendingWidgetMinHeightDp = savedInstanceState.getInt(KEY_WIDGET_MIN_H, 120)
            pendingWidgetPosture = runCatching {
                ScreenPosture.valueOf(savedInstanceState.getString(KEY_WIDGET_POSTURE, ScreenPosture.COVER_OR_PHONE.name))
            }.getOrDefault(ScreenPosture.COVER_OR_PHONE)
            val savedWpPosture = savedInstanceState.getString(KEY_WALLPAPER_POSTURE)
            if (savedWpPosture != null) {
                pendingWallpaperPosture = runCatching {
                    ScreenPosture.valueOf(savedWpPosture)
                }.getOrDefault(ScreenPosture.COVER_OR_PHONE)
            }
            val savedArtId = savedInstanceState.getString(KEY_TILE_ART_ID)
            if (savedArtId != null) {
                val savedArtPosture = runCatching {
                    ScreenPosture.valueOf(savedInstanceState.getString(KEY_TILE_ART_POSTURE, ScreenPosture.COVER_OR_PHONE.name))
                }.getOrDefault(ScreenPosture.COVER_OR_PHONE)
                pendingTileArtTarget = savedArtPosture to savedArtId
            }
        } else {
            stageIncomingCloneIntent(intent)
            stageIncomingPinRequest(intent)
        }

        applyModeExtra(intent)
        showContent()
        whenDashboardDrawn { markFullyDrawnOnce() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    graph.guide.launcherRequests.collect {
                        if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD) {
                            burnIn?.poke()
                            nav.activeLiveHub = null
                            nav.dispatch(NavEvent.Open(Overlay.Guide))
                        }
                    }
                }
                launch {
                    graph.guide.launcherSwitcherRequests.collect {
                        if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD) {
                            burnIn?.poke()
                            nav.activeLiveHub = null
                            val top = nav.state.value.overlays.lastOrNull()
                            when (top) {
                                Overlay.Setup -> Unit
                                Overlay.AppSwitcher -> nav.dispatch(NavEvent.CloseOverlay)
                                else -> nav.dispatch(NavEvent.Open(Overlay.AppSwitcher))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun markFullyDrawnOnce() {
        if (!reportedFullyDrawn) {
            reportedFullyDrawn = true
            reportFullyDrawn()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (pendingWidgetId >= 0) {
            outState.putInt(KEY_WIDGET_ID, pendingWidgetId)
            outState.putString(KEY_WIDGET_PROVIDER, pendingWidgetProviderStr)
            outState.putString(KEY_WIDGET_LABEL, pendingWidgetLabel)
            outState.putInt(KEY_WIDGET_MIN_H, pendingWidgetMinHeightDp)
            outState.putString(KEY_WIDGET_POSTURE, pendingWidgetPosture.name)
        }
        pendingTileArtTarget?.let { (p, id) ->
            outState.putString(KEY_TILE_ART_POSTURE, p.name)
            outState.putString(KEY_TILE_ART_ID, id)
        }
        outState.putString(KEY_WALLPAPER_POSTURE, pendingWallpaperPosture.name)
    }

    private fun showContent() {
        contentShown = true
        setContent {
            val unifiedLoaded by unifiedStore.loaded.collectAsState()
            val unifiedPrefs by unifiedStore.prefs.collectAsState()
            val hw by deviceDetector.snapshot.collectAsState()
            val isStarted by activityStarted.collectAsState()
            val hhPrefsState = graph.prefs.collectAsState()
            val pendingPeer by pendingDeepLinkClone.collectAsState()
            val pendingPin by pendingPinRequest.collectAsState()
            val scope = rememberCoroutineScope()

            val hasController = hw.hasExternalController || hw.hasBuiltInGamepad

            // In Hybrid Auto mode, plugging in or unplugging a controller resets temporary manual overrides.
            LaunchedEffect(hasController, unifiedPrefs.experienceMode) {
                val prev = nav.prevHasController
                if (prev != null && unifiedPrefs.experienceMode == MetroExperienceMode.HYBRID_AUTO && hasController != prev) {
                    nav.manualOverride = null
                    nav.dismissedBannerControllerId = null
                    nav.activeLiveHub = null
                }
                nav.prevHasController = hasController
            }

            // If an incoming metrostart://clone deep link or PinItemRequest arrives while in Handheld mode,
            // switch to Phone Start so the confirmation modal is shown immediately instead of being silently dropped.
            LaunchedEffect(pendingPeer, pendingPin) {
                if ((pendingPeer != null || pendingPin != null) && activeSurface == ActiveSurface.HANDHELD_DASHBOARD) {
                    nav.activeLiveHub = null
                    nav.manualOverride = ActiveSurface.PHONE_START
                }
            }

            if (!unifiedLoaded) {
                Box(Modifier.fillMaxSize().background(Color.Black))
                return@setContent
            }

            val surface = when {
                !unifiedPrefs.modeChosen || nav.showModePicker -> ActiveSurface.ONBOARDING
                nav.manualOverride != null -> nav.manualOverride!!
                unifiedPrefs.experienceMode == MetroExperienceMode.HANDHELD_ONLY -> ActiveSurface.HANDHELD_DASHBOARD
                unifiedPrefs.experienceMode == MetroExperienceMode.PHONE_ONLY -> ActiveSurface.PHONE_START
                hw.detectedForm == DetectedDeviceForm.DEDICATED_HANDHELD -> ActiveSurface.HANDHELD_DASHBOARD
                hasController && unifiedPrefs.hybridInstantSwitch -> ActiveSurface.HANDHELD_DASHBOARD
                else -> ActiveSurface.PHONE_START
            }

            SideEffect { activeSurface = surface }

            // Keep ONLY the active surface's background graph visible while MetroNotificationListener follows unifiedVisible!
            LaunchedEffect(surface, isStarted, unifiedPrefs.handheldLiveTilesEnabled) {
                val hhVis = isStarted && surface == ActiveSurface.HANDHELD_DASHBOARD
                val phVis = isStarted && (
                    surface == ActiveSurface.PHONE_START ||
                        (surface == ActiveSurface.HANDHELD_DASHBOARD && unifiedPrefs.handheldLiveTilesEnabled)
                    )
                graph.power.setVisible(hhVis)
                metroApp.setPhoneVisible(phVis)
                if (hhVis) {
                    graph.reloadRoms()
                    if (graph.prefs.filterNotNull().first().isOn(Feature.PLAY_STATS)) {
                        withTimeoutOrNull(1_500L) { graph.awaitRomsSettled() }
                        graph.stats.refresh(force = false)
                    }
                }
                if (phVis && metroApp.isPhoneGraphInitialized) {
                    phoneGraph.refreshLiveSources()
                }
            }

            // Dynamically switch orientation & system bars between Phone Start and landscape Handheld Dashboard.
            LaunchedEffect(surface) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    graph.guide.setLauncherResumed(surface == ActiveSurface.HANDHELD_DASHBOARD)
                }
                when (surface) {
                    ActiveSurface.HANDHELD_DASHBOARD -> {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        setShowSystemWallpaper(false)
                        hideSystemBars()
                    }
                    ActiveSurface.PHONE_START, ActiveSurface.ONBOARDING -> {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        if (surface == ActiveSurface.ONBOARDING) {
                            setShowSystemWallpaper(false)
                            desiredLightBarIcons = true
                            val darkStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                            enableEdgeToEdge(statusBarStyle = darkStyle, navigationBarStyle = darkStyle)
                        }
                        showSystemBars()
                        window.decorView.post { markFullyDrawnOnce() }
                    }
                }
            }

            when (surface) {
                ActiveSurface.ONBOARDING -> {
                    val accent by remember {
                        derivedStateOf { Color(hhPrefsState.value?.accentArgb ?: LauncherPrefs().accentArgb) }
                    }
                    UnifiedModeOnboardingScreen(
                        hardware = hw,
                        currentPrefs = unifiedPrefs,
                        accentColor = accent,
                        onCancel = if (unifiedPrefs.modeChosen) {
                            { nav.showModePicker = false }
                        } else {
                            null
                        },
                        onConfirm = { mode, hybridInstant, syncTheme ->
                            scope.launch {
                                unifiedStore.update {
                                    it.copy(
                                        modeChosen = true,
                                        experienceMode = mode,
                                        hybridInstantSwitch = hybridInstant,
                                        syncThemeAndWeather = syncTheme,
                                    )
                                }
                            }
                            nav.manualOverride = null
                            nav.showModePicker = false
                        },
                    )
                }

                ActiveSurface.PHONE_START -> {
                    val homeEv by homePressEvent.collectAsState()
                    val wpAdjustEv by wallpaperAdjustEvent.collectAsState()
                    val controllerId = hw.activeController?.deviceId ?: -1
                    val showAskBanner = unifiedPrefs.experienceMode == MetroExperienceMode.HYBRID_AUTO &&
                        !unifiedPrefs.hybridInstantSwitch &&
                        hasController &&
                        nav.dismissedBannerControllerId != controllerId
                    val bannerText = if (showAskBanner) {
                        "${hw.activeController?.name ?: "Controller"} connected — open Handheld Dashboard?"
                    } else {
                        null
                    }
                    CompositionLocalProvider(LocalPhoneGraph provides phoneGraph) {
                        MetroPhoneRoot(
                            pendingClonePeer = pendingPeer,
                            pendingPinRequest = pendingPin,
                            homePressNonce = homeEv.first,
                            homePressWasForeground = homeEv.second,
                            wallpaperAdjustEvent = wpAdjustEv,
                            onConfirmPendingClone = { peer ->
                                val doClone = {
                                    pendingDeepLinkClone.value = null
                                    lifecycleScope.launch {
                                        toast("Cloning from ${peer.displayHostPort}...")
                                        val msg = phoneGraph.importFromLanPeer(peer.baseUrl)
                                        toast(msg)
                                    }
                                    Unit
                                }
                                if (phoneGraph.hasAnyLockedTile.value) {
                                    phoneGraph.biometrics.authenticate(this@MainActivity, "Overwrite locked layout from clone", onSuccess = { doClone() })
                                } else {
                                    doClone()
                                }
                            },
                            onDismissPendingClone = { pendingDeepLinkClone.value = null },
                            onAcceptPinRequest = { req, posture -> acceptPinItemRequest(req, posture) },
                            onDismissPinRequest = { pendingPinRequest.value = null },
                            onSetShowSystemWallpaper = ::setShowSystemWallpaper,
                            onUpdateSystemBars = { lightBarIcons ->
                                desiredLightBarIcons = lightBarIcons
                                val style = if (lightBarIcons) {
                                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                                } else {
                                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                                }
                                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                                applySystemBarAppearance()
                            },
                            onShowToast = ::toast,
                            onPickWallpaper = { target ->
                                pendingWallpaperPosture = target
                                pickWallpaperLauncher.launch(arrayOf("image/*"))
                            },
                            onPickTileImage = { posture, tileId ->
                                pendingTileArtTarget = posture to tileId
                                pickTileImageLauncher.launch(arrayOf("image/*"))
                            },
                            onExportJsonBackup = { exportJsonLauncher.launch("metro-start-backup.json") },
                            onImportJsonBackup = { importJsonLauncher.launch(arrayOf("application/json", "text/plain")) },
                            onImportLocalAiModel = { importAiModelLauncher.launch(arrayOf("*/*")) },
                            onRequestPermission = { perm -> permissionLauncher.launch(perm) },
                            onRequestPhotoPermissions = {
                                multiPermissionLauncher.launch(CoreMediaStore.visualMediaPermissions(includeVideo = false))
                            },
                            onStartWidgetPick = { cand, posture, onDone ->
                                beginWidgetBindFlow(cand, posture, onDone)
                            },
                            onSwitchToHandheld = {
                                nav.activeLiveHub = null
                                nav.clearOverlays()
                                nav.manualOverride = ActiveSurface.HANDHELD_DASHBOARD
                            },
                            controllerConnected = hasController,
                            onOpenExperienceMode = {
                                nav.showModePicker = true
                            },
                            controllerBannerText = bannerText,
                            onAcceptControllerBanner = {
                                nav.activeLiveHub = null
                                nav.clearOverlays()
                                nav.manualOverride = ActiveSurface.HANDHELD_DASHBOARD
                            },
                            onDismissControllerBanner = {
                                nav.dismissedBannerControllerId = controllerId
                            },
                        )
                    }
                }

                ActiveSurface.HANDHELD_DASHBOARD -> {
                    val liveHubOpen = nav.activeLiveHub != null
                    val bridge = remember(unifiedStore, deviceDetector, liveHubOpen) {
                        UnifiedRuntimeBridge(
                            unifiedStore = unifiedStore,
                            deviceDetector = deviceDetector,
                            phoneGraph = phoneGraph,
                            onSwitchToPhone = {
                                nav.activeLiveHub = null
                                nav.clearOverlays()
                                nav.manualOverride = ActiveSurface.PHONE_START
                            },
                            onOpenLiveHub = { kind ->
                                nav.clearOverlays()
                                nav.activeLiveHub = kind
                            },
                            onOpenModePicker = {
                                nav.activeLiveHub = null
                                nav.clearOverlays()
                                nav.showModePicker = true
                            },
                            isLiveHubOpen = liveHubOpen,
                        )
                    }
                    val accent by remember {
                        derivedStateOf { Color(hhPrefsState.value?.accentArgb ?: LauncherPrefs().accentArgb) }
                    }
                    val hostFocus = remember { FocusRequester() }
                    var prevLiveHub by remember { mutableStateOf<HandheldLiveHubKind?>(null) }
                    LaunchedEffect(nav.activeLiveHub) {
                        if (prevLiveHub != null && nav.activeLiveHub == null) {
                            FocusQuiet.hush()
                            runCatching { hostFocus.requestFocus(FocusDirection.Enter) }
                        }
                        prevLiveHub = nav.activeLiveHub
                    }
                    CompositionLocalProvider(LocalUnifiedBridge provides bridge) {
                        Box(Modifier.fillMaxSize()) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .focusProperties { canFocus = !liveHubOpen }
                                    .focusRequester(hostFocus),
                            ) {
                                MetroHost(
                                    graph, hhPrefsState, nav,
                                    onDashboardReady = ::onDashboardReady,
                                    artTracker = artTracker,
                                    onBurnIn = { burnIn = it },
                                )
                            }
                            val hub = nav.activeLiveHub
                            if (hub != null) {
                                HandheldLiveHubOverlay(
                                    kind = hub,
                                    bridge = bridge,
                                    accent = accent,
                                    onDismiss = { nav.activeLiveHub = null },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Rebuilds the composition after DEEP sleep. Its first frame is held (the previous app stays on screen) until the
     * dashboard is laid out, every composed tile has its art again and the ROM entries are reloaded, at most
     * [DEEP_RETURN_HOLD_MS].
     */
    private fun showContentAfterDeepSleep() {
        showContent()
        val content = findViewById<View>(android.R.id.content)
        val start = SystemClock.uptimeMillis()
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val done = (dashboardReady && artTracker.pending == 0 && graph.romsSettled) ||
                    activeSurface != ActiveSurface.HANDHELD_DASHBOARD ||
                    SystemClock.uptimeMillis() - start >= DEEP_RETURN_HOLD_MS
                if (done) content.viewTreeObserver.removeOnPreDrawListener(this)
                return done
            }
        })
    }

    override fun onRestart() {
        super.onRestart()
        if (returnStartMs < 0) returnStartMs = SystemClock.uptimeMillis()
    }

    override fun onStart() {
        super.onStart()
        if (graph.isRp6 && activeSurface == ActiveSurface.HANDHELD_DASHBOARD) UiCoreAffinity.pin()
        hiddenRelease?.cancel()
        hiddenRelease = null
        if (!contentShown) showContentAfterDeepSleep()
        activityStarted.value = true
        deviceDetector.refresh()
        metroApp.refreshSystemAccentSync()
        val returningFromApp = returnStartMs >= 0
        if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD && returningFromApp) {
            lifecycleScope.launch {
                if (graph.prefs.filterNotNull().first().isOn(Feature.PLAY_STATS)) {
                    withTimeoutOrNull(1_500L) { graph.awaitRomsSettled() }
                    graph.stats.refresh(force = true)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD) {
            hideSystemBars()
        } else {
            applySystemBarAppearance()
        }
        graph.guide.setLauncherResumed(activeSurface == ActiveSurface.HANDHELD_DASHBOARD)
        if (metroApp.isPhoneGraphInitialized) {
            phoneGraph.refreshLiveSources()
        }
        val start = returnStartMs
        if (start >= 0 && returnByHome && graph.prefs.value?.internalTools == true) {
            val mode = graph.prefs.value?.inGameMode
            whenDashboardDrawn {
                Log.i(
                    PERF_TAG,
                    "home_return_ms=${SystemClock.uptimeMillis() - start} mode=${mode?.name?.lowercase()} " +
                        "art_pending=${artTracker.pending} ui_cores=${if (graph.isRp6) UiCoreAffinity.state else "off"}",
                )
            }
        }
        returnStartMs = -1L
        returnByHome = false
    }

    override fun onPause() {
        graph.guide.setLauncherResumed(false)
        super.onPause()
    }

    override fun onStop() {
        if (graph.isRp6) UiCoreAffinity.unpin()
        super.onStop()
        activityStarted.value = false
        wakeKeys.clear()
        wakeTouch = false
        wakeStick = false
        analogTriggers.reset()
        gpuWarmer?.release()
        graph.power.setVisible(false)
        metroApp.setPhoneVisible(false)
        if (metroApp.isPhoneGraphInitialized) {
            phoneGraph.lanClone.stop()
            phoneGraph.biometrics.lockAllFolders()
        }
        val iconAccentArgb = when {
            metroApp.isPhoneGraphInitialized &&
                phoneGraph.settings.prefs.value.dynamicSystemAccent &&
                (activeSurface == ActiveSurface.PHONE_START || unifiedStore.prefs.value.syncThemeAndWeather) ->
                getColor(android.R.color.system_accent1_500)
            activeSurface == ActiveSurface.PHONE_START && metroApp.isPhoneGraphInitialized ->
                phoneGraph.settings.prefs.value.accentArgb
            else ->
                graph.prefs.value?.accentArgb
        }
        iconAccentArgb?.let { LauncherIcon.sync(applicationContext, it) }
        if (contentShown) {
            hiddenRelease = lifecycleScope.launch {
                delay(RELEASE_DELAY_MS)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
                if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD &&
                    graph.prefs.value?.inGameMode == InGameMode.DEEP &&
                    !resultPending
                ) {
                    sleepDeep()
                } else {
                    releaseMemory()
                }
                collectGarbage()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (metroApp.isPhoneGraphInitialized) {
            phoneGraph.lanClone.stop()
        }
    }

    @Deprecated("Overridden only to track pending results; the registry still owns them.")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        super.startActivityForResult(intent, requestCode, options)
        resultPending = true
    }

    @Deprecated("Overridden only to track pending results; the registry still dispatches them.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        resultPending = false
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun sleepDeep() {
        if (graph.isRp6) UiCoreAffinity.unpin()
        findViewById<ViewGroup>(android.R.id.content).removeAllViews()
        contentShown = false
        dashboardReady = false
        graph.releaseRoms()
        releaseMemory()
    }

    private fun releaseMemory() {
        graph.power.releaseMemory()
        clearPackageIcons()
        if (metroApp.isPhoneGraphInitialized) {
            phoneGraph.releaseMemory(aggressive = true)
        }
    }

    private suspend fun collectGarbage() {
        delay(GC_DELAY_MS)
        withContext(Dispatchers.Default) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            Runtime.getRuntime().gc()
            if (graph.isRp6) UiCoreAffinity.purge()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            releaseMemory()
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && metroApp.isPhoneGraphInitialized) {
            phoneGraph.releaseMemory(aggressive = false)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD) {
            burnIn?.poke()
            if (graph.isRp6) {
                (gpuWarmer ?: GpuWarmer().also { gpuWarmer = it }).poke()
                UiCoreAffinity.pin()
            }
        }
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (activeSurface != ActiveSurface.HANDHELD_DASHBOARD) {
            return super.dispatchKeyEvent(event)
        }
        val code = event.keyCode
        if ((event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) &&
            analogTriggers.onDigital(event.deviceId, code, event.action == KeyEvent.ACTION_DOWN)
        ) {
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (wakeKeys.get(code)) return true
            if (burnIn?.poke() == true) {
                wakeKeys.put(code, true)
                return true
            }
        } else if (event.action == KeyEvent.ACTION_UP && wakeKeys.get(code)) {
            wakeKeys.delete(code)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (activeSurface != ActiveSurface.HANDHELD_DASHBOARD) {
            return super.dispatchTouchEvent(ev)
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && burnIn?.poke() == true) wakeTouch = true
        if (wakeTouch) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) wakeTouch = false
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (activeSurface != ActiveSurface.HANDHELD_DASHBOARD) {
            return super.dispatchGenericMotionEvent(ev)
        }
        val src = ev.source
        if (src and (InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD) != 0 && ev.actionMasked == MotionEvent.ACTION_MOVE) {
            val leftTrigger = maxOf(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rightTrigger = maxOf(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS))
            val active = deflected(ev, MotionEvent.AXIS_X) || deflected(ev, MotionEvent.AXIS_Y) ||
                deflected(ev, MotionEvent.AXIS_Z) || deflected(ev, MotionEvent.AXIS_RZ) ||
                deflected(ev, MotionEvent.AXIS_HAT_X) || deflected(ev, MotionEvent.AXIS_HAT_Y) ||
                leftTrigger > STICK_POKE_THRESHOLD || rightTrigger > STICK_POKE_THRESHOLD
            if (active) {
                if (burnIn?.poke() == true) wakeStick = true
            } else if (wakeStick) {
                wakeStick = false
                return true
            }
            if (wakeStick) return true
            analogTriggers.onAxes(ev.deviceId, leftTrigger, rightTrigger) { code, down ->
                dispatchSyntheticTrigger(ev, code, down)
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    @SuppressLint("RestrictedApi")
    private fun dispatchSyntheticTrigger(ev: MotionEvent, keyCode: Int, down: Boolean) {
        val keyEvent = KeyEvent(
            ev.eventTime,
            ev.eventTime,
            if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            keyCode,
            0,
            0,
            ev.deviceId,
            0,
            0,
            InputDevice.SOURCE_GAMEPAD,
        )
        super.dispatchKeyEvent(keyEvent)
    }

    private fun deflected(ev: MotionEvent, axis: Int) = Math.abs(ev.getAxisValue(axis)) > STICK_POKE_THRESHOLD

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stageIncomingCloneIntent(intent)
        stageIncomingPinRequest(intent)
        applyModeExtra(intent)
        if (!intent.hasCategory(Intent.CATEGORY_HOME)) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && returnStartMs < 0) {
            returnStartMs = SystemClock.uptimeMillis()
        }
        if (returnStartMs >= 0) returnByHome = true
        val broughtToFront = intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT != 0
        val wasVisible = hasWindowFocus() && !broughtToFront
        if (activeSurface == ActiveSurface.PHONE_START) {
            homePressEvent.value = (homePressEvent.value.first + 1) to wasVisible
        } else {
            nav.activeLiveHub = null
            nav.dispatch(NavEvent.HomePressed(wasVisible = wasVisible, atMs = SystemClock.uptimeMillis()))
        }
    }

    private fun applyModeExtra(intent: Intent?) {
        val raw = intent?.getStringExtra(EXTRA_IN_GAME_MODE) ?: return
        val mode = InGameMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        lifecycleScope.launch {
            if (!graph.prefs.filterNotNull().first().internalTools) {
                Log.w(PERF_TAG, "$EXTRA_IN_GAME_MODE ignored: internal tools are locked")
                return@launch
            }
            if (mode == null) {
                val safe = raw.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
                Log.w(PERF_TAG, "unknown $EXTRA_IN_GAME_MODE '$safe'")
                return@launch
            }
            graph.settings.update { it.copy(inGameMode = mode) }
            Log.i(PERF_TAG, "inGameMode=${mode.name.lowercase()}")
        }
    }

    private fun onDashboardReady(ready: Boolean) {
        dashboardReady = ready
        if (ready && onNextDashboardFrame.isNotEmpty()) commitNextFrame()
    }

    private fun whenDashboardDrawn(action: () -> Unit) {
        onNextDashboardFrame += action
        if (dashboardReady) commitNextFrame()
    }

    private fun commitNextFrame() {
        val actions = onNextDashboardFrame.toList()
        onNextDashboardFrame.clear()
        val decor = window.decorView
        decor.viewTreeObserver.registerFrameCommitCallback { actions.forEach { it() } }
        decor.invalidate()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (activeSurface == ActiveSurface.HANDHELD_DASHBOARD) {
            hideSystemBars()
        } else {
            applySystemBarAppearance()
        }
    }

    private fun applySystemBarAppearance() {
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !desiredLightBarIcons
            isAppearanceLightNavigationBars = !desiredLightBarIcons
        }
    }

    private fun setShowSystemWallpaper(show: Boolean) {
        if (desiredShowWallpaper == show) return
        desiredShowWallpaper = show
        if (show) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
            window.setFormat(PixelFormat.OPAQUE)
        }
        applySystemBarAppearance()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun showSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        applySystemBarAppearance()
    }

    private fun stageIncomingPinRequest(intent: Intent?) {
        val launcherApps = getSystemService(LauncherApps::class.java) ?: return
        val req = intent?.let { runCatching { launcherApps.getPinItemRequest(it) }.getOrNull() } ?: return
        if (req.isValid) pendingPinRequest.value = req
    }

    private fun acceptPinItemRequest(req: LauncherApps.PinItemRequest, posture: ScreenPosture) {
        pendingPinRequest.value = null
        if (!req.isValid) return
        when (req.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> {
                val sc = req.shortcutInfo ?: return
                if (runCatching { req.accept() }.getOrDefault(false)) {
                    val label = (sc.shortLabel ?: sc.longLabel)?.toString()?.trim()?.ifEmpty { "Shortcut" } ?: "Shortcut"
                    lifecycleScope.launch {
                        phoneGraph.layouts.pinTile(posture, TileKind.AppShortcut(sc.`package`, sc.id, label), TileSpan.MEDIUM)
                        toast("Pinned $label to Start.")
                    }
                }
            }
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> {
                val info = req.getAppWidgetProviderInfo(this) ?: return
                val wid = phoneGraph.widgets.allocateId()
                val extras = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, wid) }
                if (runCatching { req.accept(extras) }.getOrDefault(false)) {
                    val label = runCatching { info.loadLabel(packageManager) }.getOrNull()?.trim().orEmpty().ifEmpty { "Widget" }
                    val density = resources.displayMetrics.density.coerceAtLeast(1f)
                    val minH = (info.minHeight / density).toInt()
                    val span = if (minH >= 190) TileSpan.LARGE else TileSpan.WIDE
                    lifecycleScope.launch {
                        phoneGraph.layouts.pinTile(posture, TileKind.Widget(wid, info.provider.flattenToShortString(), label), span)
                        toast("Pinned $label widget to Start.")
                    }
                } else {
                    phoneGraph.widgets.deleteId(wid)
                }
            }
        }
    }

    // --- Metro Phone Start helpers (deep links, capped backup I/O, widget bind/configure) ---

    private fun stageIncomingCloneIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "metrostart" || data.host != "clone") return
        val parsed = PhoneLanCloneServer.parseLanPeer(data.toString())
        intent.data = null
        if (parsed != null) {
            pendingDeepLinkClone.value = parsed
        } else {
            toast("Invalid Metro Start clone link.")
        }
    }

    private fun readUriTextCapped(uri: Uri, maxBytes: Int): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            val out = ByteArrayOutputStream(4096)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) return@runCatching null
                out.write(buf, 0, n)
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }
    }.getOrNull()

    private fun beginWidgetBindFlow(
        cand: InstalledWidgetCandidate,
        posture: ScreenPosture,
        onDone: () -> Unit,
    ) {
        val wid = phoneGraph.widgets.allocateId()
        pendingWidgetId = wid
        pendingWidgetProviderStr = cand.provider.flattenToShortString()
        pendingWidgetLabel = cand.label
        pendingWidgetMinHeightDp = cand.minHeightDp
        pendingWidgetPosture = posture
        onWidgetFinished = onDone

        if (phoneGraph.widgets.tryBindDirect(wid, cand.provider)) {
            launchWidgetConfigureOrPin(wid, pendingWidgetProviderStr!!, cand.label, cand.minHeightDp)
        } else {
            val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, cand.provider)
            }
            runCatching { bindWidgetLauncher.launch(bindIntent) }.onFailure {
                phoneGraph.widgets.deleteId(wid)
                clearPendingWidget()
            }
        }
    }

    private fun launchWidgetConfigureOrPin(wid: Int, providerStr: String, label: String, minHeightDp: Int) {
        val info = phoneGraph.widgets.manager.getAppWidgetInfo(wid)
        val cfg = info?.configure
        if (cfg != null) {
            val cfgIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                component = cfg
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid)
            }
            val launched = runCatching {
                configureWidgetLauncher.launch(cfgIntent)
                true
            }.getOrDefault(false)
            if (launched) return
        }
        pinWidgetTile(wid, providerStr, label, minHeightDp)
    }

    private fun pinWidgetTile(wid: Int, providerStr: String, label: String, minHeightDp: Int) {
        val posture = pendingWidgetPosture
        val finish = onWidgetFinished
        clearPendingWidget()
        lifecycleScope.launch {
            val span = if (minHeightDp >= 190) TileSpan.LARGE else TileSpan.WIDE
            phoneGraph.layouts.pinTile(
                posture = posture,
                kind = TileKind.Widget(wid, providerStr, label),
                span = span,
            )
            finish?.invoke()
        }
    }

    private fun clearPendingWidget() {
        pendingWidgetId = -1
        pendingWidgetProviderStr = null
        pendingWidgetLabel = "Widget"
        pendingWidgetMinHeightDp = 120
        onWidgetFinished = null
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val STICK_POKE_THRESHOLD = 0.5f
        const val EXTRA_IN_GAME_MODE = "metro.inGameMode"
        const val PERF_TAG = "MetroPerf"
        const val RELEASE_DELAY_MS = 5_000L
        const val GC_DELAY_MS = 1_000L
        const val DEEP_RETURN_HOLD_MS = 300L
        const val KEY_WIDGET_ID = "pending_widget_id"
        const val KEY_WIDGET_PROVIDER = "pending_widget_provider"
        const val KEY_WIDGET_LABEL = "pending_widget_label"
        const val KEY_WIDGET_MIN_H = "pending_widget_min_h"
        const val KEY_WIDGET_POSTURE = "pending_widget_posture"
        const val KEY_TILE_ART_ID = "pending_tile_art_id"
        const val KEY_TILE_ART_POSTURE = "pending_tile_art_posture"
        const val KEY_WALLPAPER_POSTURE = "pending_wallpaper_posture"
    }
}

/**
 * Everything the handheld dashboard draws: theme, graph, OLED and tile-opacity locals, the key overlay and [MetroRoot].
 * Shared with the UI tests.
 */
@Composable
fun MetroHost(
    graph: AppGraph,
    prefs: State<LauncherPrefs?>,
    nav: NavModel,
    onDashboardReady: (Boolean) -> Unit = {},
    artTracker: ArtTracker = remember { ArtTracker() },
    onBurnIn: (BurnInState?) -> Unit = {},
) {
    val ready by remember { derivedStateOf { prefs.value != null } }
    if (!ready) return
    val accentArgb by remember { derivedStateOf { prefs.value?.accentArgb ?: LauncherPrefs().accentArgb } }
    val tileTextColor by remember { derivedStateOf { prefs.value?.tileTextColor ?: LauncherPrefs().tileTextColor } }
    val oled by remember { derivedStateOf { prefs.value?.oled ?: LauncherPrefs().oled } }
    val tileAlpha by remember { derivedStateOf { if (oled) 1f else prefs.value?.tileAlpha ?: 1f } }
    val keyOverlay by remember { derivedStateOf { prefs.value?.keyOverlay == true } }
    val burnInOn by remember { derivedStateOf { prefs.value?.isOn(Feature.ANTI_BURN_IN) ?: true } }
    val burnInState = rememberBurnInState(burnInOn)
    val burnInActive = if (burnInOn) burnInState else null
    DisposableEffect(burnInActive) {
        onBurnIn(burnInActive)
        onDispose { onBurnIn(null) }
    }
    val readPrefs = remember { { prefs.value ?: LauncherPrefs() } }
    MetroTheme(accent = Color(accentArgb)) {
        val zoom = remember { LaunchZoomState() }
        CompositionLocalProvider(
            LocalAppGraph provides graph,
            LocalOled provides oled,
            LocalTileAlpha provides tileAlpha,
            LocalTileTextColor provides tileTextColor,
            LocalLaunchZoom provides zoom,
            LocalArtTracker provides artTracker,
            LocalUiMemory provides nav.ui,
            LocalBurnIn provides burnInActive,
        ) {
            Box(Modifier.fillMaxSize()) {
                KeyDebugOverlay(enabled = keyOverlay) {
                    val state = nav.state.collectAsState()
                    MetroRoot(
                        nav = state,
                        liveNav = nav.state::value,
                        prefs = readPrefs,
                        zoom = zoom,
                        onEvent = nav::dispatch,
                        onDashboardReady = onDashboardReady,
                    )
                }
                BurnInDimLayer()
            }
        }
    }
}

/** Navigation & unified surface state, kept across configuration changes and DEEP sleep. */
class NavModel : ViewModel() {
    private val _state = MutableStateFlow(NavState())
    val state: StateFlow<NavState> = _state.asStateFlow()

    /** View state that must survive DEEP sleep, see [UiMemory]. */
    val ui = UiMemory()

    // Unified mode & overlay state kept in ViewModel so DEEP sleep & orientation/config changes NEVER lose it!
    var manualOverride by mutableStateOf<ActiveSurface?>(null)
    var showModePicker by mutableStateOf(false)
    var dismissedBannerControllerId by mutableStateOf<Int?>(null)
    var activeLiveHub by mutableStateOf<HandheldLiveHubKind?>(null)
    var prevHasController: Boolean? = null

    fun clearOverlays() {
        _state.update { if (it.overlays.isEmpty()) it else it.copy(overlays = emptyList()) }
    }

    fun dispatch(event: NavEvent) {
        _state.update { s ->
            val next = reduce(s, event)
            val setupLost = Overlay.Setup in s.overlays && Overlay.Setup !in next.overlays
            if (event is NavEvent.HomePressed && setupLost) {
                next.copy(overlays = listOf(Overlay.Setup), effect = null)
            } else {
                next
            }
        }
    }
}
