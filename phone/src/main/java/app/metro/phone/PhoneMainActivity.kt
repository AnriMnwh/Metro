package app.metro.phone

import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import app.metro.core.model.AppKey
import app.metro.core.system.CoreMediaStore
import app.metro.core.system.DevicePostureClass
import app.metro.core.system.FoldablePostureClassifier
import app.metro.phone.data.StartLayoutStore
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.system.InstalledWidgetCandidate
import app.metro.phone.system.ParsedLanPeer
import app.metro.phone.system.PhoneLanCloneServer
import app.metro.phone.ui.components.CutoutWallpaperState
import app.metro.phone.ui.components.FullStartWallpaperLayer
import app.metro.phone.ui.components.LocalCutoutWallpaper
import app.metro.phone.ui.components.rememberStartWallpaperBitmap
import app.metro.phone.ui.motion.LocalTurnstile
import app.metro.phone.ui.motion.TurnstileHostEffect
import app.metro.phone.ui.motion.TurnstileState
import app.metro.phone.ui.motion.predictiveBackTurnstile
import app.metro.phone.ui.screens.AddTileAndWidgetSheet
import app.metro.phone.ui.screens.AllAppsScreen
import app.metro.phone.ui.screens.MetroMiniHubOverlay
import app.metro.phone.ui.screens.MetroMiniHubType
import app.metro.phone.ui.screens.MetroOutlineChip
import app.metro.phone.ui.screens.PhoneSettingsScreen
import app.metro.phone.ui.screens.SetupWizardScreen
import app.metro.phone.ui.screens.StartScreen
import app.metro.phone.ui.screens.WallpaperAdjustOverlay
import app.metro.phone.ui.theme.FocusProfile
import app.metro.phone.ui.theme.HomeButtonAction
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.MetroPhoneTheme
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.WallpaperStyle
import java.io.ByteArrayOutputStream
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface ActiveOverlay {
    data object None : ActiveOverlay
    data object SetupWizard : ActiveOverlay
    data class Settings(val initialPivot: Int = 0) : ActiveOverlay
    data object AddTile : ActiveOverlay
    data class MiniHub(val type: MetroMiniHubType) : ActiveOverlay
    data class AdjustWallpaper(val targetPosture: ScreenPosture) : ActiveOverlay
}

class PhoneMainActivity : ComponentActivity() {
    private val graph: PhoneGraph get() = (application as PhoneApp).graph

    private var pendingWidgetId: Int = -1
    private var pendingWidgetProviderStr: String? = null
    private var pendingWidgetLabel: String = "Widget"
    private var pendingWidgetMinHeightDp: Int = 120
    private var pendingWidgetPosture: ScreenPosture = ScreenPosture.COVER_OR_PHONE
    private var onWidgetFinished: (() -> Unit)? = null

    /** Pending `metrostart://clone` deep link requiring explicit user confirmation before overwriting Start! */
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
                if (graph.settings.importWallpaper(uri, target)) {
                    wallpaperAdjustEvent.value = ((wallpaperAdjustEvent.value?.first ?: 0) + 1) to target
                }
            }
        }
    }

    private val pickTileImageLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = pendingTileArtTarget
        pendingTileArtTarget = null
        if (uri != null && target != null) {
            lifecycleScope.launch {
                val ok = graph.settings.importTileImage(target.second, uri)
                if (ok) {
                    graph.layouts.setTileImageVersion(target.first, target.second, clear = false)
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
                val json = graph.layouts.exportBackupJson(graph.settings.exportPrefsJson())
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
                    val ok = raw != null && graph.layouts.importBackupJson(
                        rawJson = raw,
                        onWidgetRemoved = { wid -> graph.widgets.deleteId(wid) },
                        onRestorePrefs = { pj -> graph.settings.applyPrefsJson(pj) },
                    )
                    toast(if (ok) "Metro Start backup & theme restored." else "Invalid or oversized backup file.")
                }
            }
            if (graph.hasAnyLockedTile.value) {
                graph.biometrics.authenticate(this, "Authenticate to overwrite locked layout", onSuccess = { doImport() })
            } else {
                doImport()
            }
        }
    }

    private val importAiModelLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                toast("Importing AI model...")
                val ok = graph.aiRuntime.importLocalTier2Model(uri)
                toast(if (ok) "On-device AI model imported and ready." else "Could not import model file.")
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        graph.refreshLiveSources(forceContacts = true)
    }

    private val multiPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        graph.refreshLiveSources(forceContacts = true)
    }

    private val bindWidgetLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val wid = pendingWidgetId
        val prov = pendingWidgetProviderStr
        if (res.resultCode == RESULT_OK && wid >= 0 && prov != null) {
            launchWidgetConfigureOrPin(wid, prov, pendingWidgetLabel, pendingWidgetMinHeightDp)
        } else {
            if (wid >= 0) graph.widgets.deleteId(wid)
            clearPendingWidget()
        }
    }

    private val configureWidgetLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val wid = pendingWidgetId
        val prov = pendingWidgetProviderStr
        if (res.resultCode == RESULT_OK && wid >= 0 && prov != null) {
            pinWidgetTile(wid, prov, pendingWidgetLabel, pendingWidgetMinHeightDp)
        } else {
            if (wid >= 0) graph.widgets.deleteId(wid)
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

        setContent {
            CompositionLocalProvider(LocalPhoneGraph provides graph) {
                val pendingPeer by pendingDeepLinkClone.collectAsState()
                val pendingPin by pendingPinRequest.collectAsState()
                val homeEv by homePressEvent.collectAsState()
                val wpAdjustEv by wallpaperAdjustEvent.collectAsState()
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
                                val msg = graph.importFromLanPeer(peer.baseUrl)
                                toast(msg)
                            }
                            Unit
                        }
                        if (graph.hasAnyLockedTile.value) {
                            graph.biometrics.authenticate(this@PhoneMainActivity, "Overwrite locked layout from clone", onSuccess = { doClone() })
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
                )
            }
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
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stageIncomingCloneIntent(intent)
        stageIncomingPinRequest(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            val alreadyFg = graph.visible.value
            homePressEvent.value = (homePressEvent.value.first + 1) to alreadyFg
        }
    }

    override fun onStart() {
        super.onStart()
        graph.setVisible(true)
    }

    override fun onResume() {
        super.onResume()
        applySystemBarAppearance()
        graph.refreshLiveSources()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBarAppearance()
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
                        graph.layouts.pinTile(posture, TileKind.AppShortcut(sc.`package`, sc.id, label), TileSpan.MEDIUM)
                        toast("Pinned $label to Start.")
                    }
                }
            }
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> {
                val info = req.getAppWidgetProviderInfo(this) ?: return
                val wid = graph.widgets.allocateId()
                val extras = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, wid) }
                if (runCatching { req.accept(extras) }.getOrDefault(false)) {
                    val label = runCatching { info.loadLabel(packageManager) }.getOrNull()?.trim().orEmpty().ifEmpty { "Widget" }
                    val density = resources.displayMetrics.density.coerceAtLeast(1f)
                    val minH = (info.minHeight / density).toInt()
                    val span = if (minH >= 190) TileSpan.LARGE else TileSpan.WIDE
                    lifecycleScope.launch {
                        graph.layouts.pinTile(posture, TileKind.Widget(wid, info.provider.flattenToShortString(), label), span)
                        toast("Pinned $label widget to Start.")
                    }
                } else {
                    graph.widgets.deleteId(wid)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        graph.setVisible(false)
        graph.lanClone.stop()
        graph.biometrics.lockAllFolders()
    }

    override fun onDestroy() {
        super.onDestroy()
        graph.lanClone.stop()
    }

    private fun stageIncomingCloneIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "metrostart" || data.host != "clone") return
        val parsed = PhoneLanCloneServer.parseLanPeer(data.toString())
        // Clear data so configuration changes never replay the deep link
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
        val wid = graph.widgets.allocateId()
        pendingWidgetId = wid
        pendingWidgetProviderStr = cand.provider.flattenToShortString()
        pendingWidgetLabel = cand.label
        pendingWidgetMinHeightDp = cand.minHeightDp
        pendingWidgetPosture = posture
        onWidgetFinished = onDone

        if (graph.widgets.tryBindDirect(wid, cand.provider)) {
            launchWidgetConfigureOrPin(wid, pendingWidgetProviderStr!!, cand.label, cand.minHeightDp)
        } else {
            val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, cand.provider)
            }
            runCatching { bindWidgetLauncher.launch(bindIntent) }.onFailure {
                graph.widgets.deleteId(wid)
                clearPendingWidget()
            }
        }
    }

    private fun launchWidgetConfigureOrPin(wid: Int, providerStr: String, label: String, minHeightDp: Int) {
        val info = graph.widgets.manager.getAppWidgetInfo(wid)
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
            graph.layouts.pinTile(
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
        const val KEY_WIDGET_ID = "pending_widget_id"
        const val KEY_WIDGET_PROVIDER = "pending_widget_provider"
        const val KEY_WIDGET_LABEL = "pending_widget_label"
        const val KEY_WIDGET_MIN_H = "pending_widget_min_h"
        const val KEY_WIDGET_POSTURE = "pending_widget_posture"
        const val KEY_TILE_ART_ID = "pending_tile_art_id"
        const val KEY_TILE_ART_POSTURE = "pending_tile_art_posture"
    }
}

@Composable
fun MetroPhoneRoot(
    pendingClonePeer: ParsedLanPeer?,
    pendingPinRequest: LauncherApps.PinItemRequest? = null,
    homePressNonce: Int,
    homePressWasForeground: Boolean = true,
    wallpaperAdjustEvent: Pair<Int, ScreenPosture>? = null,
    onConfirmPendingClone: (ParsedLanPeer) -> Unit,
    onDismissPendingClone: () -> Unit,
    onAcceptPinRequest: (LauncherApps.PinItemRequest, ScreenPosture) -> Unit = { _, _ -> },
    onDismissPinRequest: () -> Unit = {},
    onSetShowSystemWallpaper: (Boolean) -> Unit = {},
    onUpdateSystemBars: (lightBarIcons: Boolean) -> Unit,
    onShowToast: (String) -> Unit,
    onPickWallpaper: (ScreenPosture) -> Unit,
    onPickTileImage: (ScreenPosture, String) -> Unit,
    onExportJsonBackup: () -> Unit,
    onImportJsonBackup: () -> Unit,
    onImportLocalAiModel: (() -> Unit)? = null,
    onRequestPermission: (String) -> Unit,
    onRequestPhotoPermissions: () -> Unit,
    onStartWidgetPick: (InstalledWidgetCandidate, ScreenPosture, () -> Unit) -> Unit,
    onSwitchToHandheld: (() -> Unit)? = null,
    controllerConnected: Boolean = false,
    onOpenExperienceMode: (() -> Unit)? = null,
    controllerBannerText: String? = null,
    onAcceptControllerBanner: (() -> Unit)? = null,
    onDismissControllerBanner: (() -> Unit)? = null,
) {
    val graph = LocalPhoneGraph.current
    val scope = rememberCoroutineScope()
    val prefs by graph.settings.prefs.collectAsState()
    val prefsLoaded by graph.settings.loaded.collectAsState()
    val hour24 by remember {
        graph.clockBattery.snapshot.map { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }.distinctUntilChanged()
    }.collectAsState(initial = Calendar.getInstance().get(Calendar.HOUR_OF_DAY))

    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { containerSize.width.toDp().value }
    val windowHeightDp = with(density) { containerSize.height.toDp().value }
    val view = LocalView.current
    val context = LocalContext.current
    val isExternalDisplay = FoldablePostureClassifier.isExternalDisplay(view.display?.displayId)
    val posture = when (FoldablePostureClassifier.classify(windowWidthDp, windowHeightDp, isExternalDisplay)) {
        DevicePostureClass.EXPANDED_INNER -> ScreenPosture.UNFOLDED_INNER
        DevicePostureClass.COMPACT_OR_COVER -> ScreenPosture.COVER_OR_PHONE
    }
    val columns = if (posture == ScreenPosture.UNFOLDED_INNER) prefs.innerColumns else prefs.coverColumns

    val activeFocus = remember(prefs, hour24) { prefs.effectiveFocusProfile(hour24) }
    val effectiveLightTheme = prefs.lightTheme && activeFocus != FocusProfile.QUIET_NIGHT

    val accentColor = if (prefs.dynamicSystemAccent) {
        colorResource(android.R.color.system_accent1_500)
    } else {
        Color(prefs.accentArgb)
    }

    var editMode by remember { mutableStateOf(false) }
    var selectedEditTileId by remember { mutableStateOf<String?>(null) }
    var expandedFolderId by remember { mutableStateOf<String?>(null) }
    var overlay by remember { mutableStateOf<ActiveOverlay>(ActiveOverlay.None) }
    var dismissedFirstRunWizard by remember { mutableStateOf(false) }
    var backScrubFraction by remember { mutableFloatStateOf(0f) }
    var focusSearchNonce by remember { mutableIntStateOf(0) }
    var localModalOpen by remember { mutableStateOf(false) }
    var dismissLocalModalsNonce by remember { mutableIntStateOf(0) }
    var handledAdjustNonce by remember { mutableIntStateOf(wallpaperAdjustEvent?.first ?: 0) }

    LaunchedEffect(wallpaperAdjustEvent) {
        val ev = wallpaperAdjustEvent ?: return@LaunchedEffect
        if (ev.first != handledAdjustNonce) {
            handledAdjustNonce = ev.first
            overlay = ActiveOverlay.AdjustWallpaper(ev.second)
        }
    }

    // Wait for DataStore to load before deciding first-run Setup Wizard (prevents cold-launch flash!)
    val effectiveOverlay = if (prefsLoaded && !prefs.onboardingCompleted && !dismissedFirstRunWizard && overlay == ActiveOverlay.None) {
        ActiveOverlay.SetupWizard
    } else {
        overlay
    }

    // Keep native Android status bar icon color synced to actual top-band brightness (even on Light + Translucent/System Wallpaper!)
    val isSystemWallpaper = prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER
    val showSystemWallpaperWindow = isSystemWallpaper && effectiveOverlay == ActiveOverlay.None
    LaunchedEffect(showSystemWallpaperWindow) {
        onSetShowSystemWallpaper(showSystemWallpaperWindow)
    }

    val useLightStatusIcons = !effectiveLightTheme ||
        (effectiveOverlay == ActiveOverlay.None && (
            prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT ||
                prefs.wallpaperStyle == WallpaperStyle.SYSTEM_LIVE_WALLPAPER
            ))
    LaunchedEffect(useLightStatusIcons) {
        onUpdateSystemBars(useLightStatusIcons)
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    LaunchedEffect(isSystemWallpaper, view) {
        if (!isSystemWallpaper) return@LaunchedEffect
        val wm = WallpaperManager.getInstance(context)
        runCatching { wm.setWallpaperOffsetSteps(0.5f, 1f) }
        snapshotFlow { (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f) }
            .collect { frac ->
                val token = view.windowToken
                if (token != null) {
                    runCatching { wm.setWallpaperOffsets(token, frac, 0.5f) }
                }
            }
    }
    val startScrollState = rememberScrollState()
    val turnstile = remember { TurnstileState() }
    TurnstileHostEffect(turnstile, prefs.launchTransition)

    var rootW by remember { mutableIntStateOf(1080) }
    var rootH by remember { mutableIntStateOf(2400) }

    val useInnerWallpaper = prefs.separateFoldedUnfoldedWallpapers &&
        posture == ScreenPosture.UNFOLDED_INNER &&
        prefs.hasInnerWallpaper
    val activeWpFile = if (useInnerWallpaper) graph.settings.innerWallpaperFile else graph.settings.wallpaperFile
    val activeHasWp = if (useInnerWallpaper) prefs.hasInnerWallpaper else prefs.hasWallpaper
    val activeWpVersion = if (useInnerWallpaper) prefs.innerWallpaperVersion else prefs.wallpaperVersion
    val activeWpZoom = if (useInnerWallpaper) prefs.innerWallpaperZoom else prefs.wallpaperZoom
    val activeWpPanX = if (useInnerWallpaper) prefs.innerWallpaperPanX else prefs.wallpaperPanX
    val activeWpPanY = if (useInnerWallpaper) prefs.innerWallpaperPanY else prefs.wallpaperPanY

    val wallpaperBmp = rememberStartWallpaperBitmap(
        file = activeWpFile,
        hasCustomWallpaper = activeHasWp,
        wallpaperVersion = activeWpVersion,
        accent = accentColor,
        style = prefs.wallpaperStyle,
    )

    val cutoutState = remember(
        wallpaperBmp, prefs.wallpaperStyle, prefs.wallpaperDim,
        activeWpZoom, activeWpPanX, activeWpPanY,
        rootW, rootH, startScrollState, pagerState,
    ) {
        CutoutWallpaperState(
            bitmap = wallpaperBmp,
            style = prefs.wallpaperStyle,
            dimAlpha = prefs.wallpaperDim,
            zoom = activeWpZoom,
            panX = activeWpPanX,
            panY = activeWpPanY,
            rootWidthPx = rootW,
            rootHeightPx = rootH,
            scrollOffsetPx = { startScrollState.value.toFloat() },
            pagerFraction = { (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 1f) },
        )
    }

    val canInterceptBack = pendingClonePeer != null ||
        pendingPinRequest != null ||
        effectiveOverlay != ActiveOverlay.None ||
        editMode ||
        expandedFolderId != null ||
        pagerState.currentPage != 0

    PredictiveBackHandler(enabled = canInterceptBack) { progressFlow ->
        try {
            progressFlow.collect { ev ->
                backScrubFraction = ev.progress.coerceIn(0f, 1f)
                turnstile.scrubPredictiveBack(backScrubFraction)
            }
            backScrubFraction = 0f
            turnstile.finishOrCancelPredictiveBack()
            when {
                pendingClonePeer != null -> onDismissPendingClone()
                pendingPinRequest != null -> onDismissPinRequest()
                effectiveOverlay == ActiveOverlay.SetupWizard -> {
                    dismissedFirstRunWizard = true
                    overlay = ActiveOverlay.None
                    scope.launch { graph.settings.update { it.copy(onboardingCompleted = true) } }
                }
                effectiveOverlay != ActiveOverlay.None -> overlay = ActiveOverlay.None
                editMode -> {
                    editMode = false
                    selectedEditTileId = null
                }
                expandedFolderId != null -> {
                    expandedFolderId?.let { graph.biometrics.lockFolder(it) }
                    expandedFolderId = null
                }
                pagerState.currentPage != 0 -> scope.launch { pagerState.animateScrollToPage(0) }
            }
        } catch (_: CancellationException) {
            backScrubFraction = 0f
            turnstile.finishOrCancelPredictiveBack()
        }
    }

    // Handle hardware/gesture Home press while Metro Start is active!
    // When returning from an external app (homePressWasForeground == false), always land cleanly on Start page 0!
    LaunchedEffect(homePressNonce) {
        if (homePressNonce == 0) return@LaunchedEffect
        if (pendingClonePeer != null) onDismissPendingClone()
        if (pendingPinRequest != null) onDismissPinRequest()
        if (localModalOpen) dismissLocalModalsNonce++
        if (!homePressWasForeground) {
            if (effectiveOverlay == ActiveOverlay.SetupWizard) return@LaunchedEffect
            overlay = ActiveOverlay.None
            editMode = false
            selectedEditTileId = null
            if (expandedFolderId != null) {
                expandedFolderId?.let { graph.biometrics.lockFolder(it) }
                expandedFolderId = null
            }
            if (pagerState.currentPage != 0) pagerState.animateScrollToPage(0)
            return@LaunchedEffect
        }
        when {
            effectiveOverlay == ActiveOverlay.SetupWizard -> Unit
            effectiveOverlay != ActiveOverlay.None -> overlay = ActiveOverlay.None
            localModalOpen -> Unit
            editMode -> {
                editMode = false
                selectedEditTileId = null
            }
            expandedFolderId != null -> {
                expandedFolderId?.let { graph.biometrics.lockFolder(it) }
                expandedFolderId = null
            }
            pagerState.currentPage != 0 -> pagerState.animateScrollToPage(0)
            startScrollState.value > 20 -> startScrollState.animateScrollTo(0)
            else -> when (prefs.homeButtonAction) {
                HomeButtonAction.SCROLL_TO_TOP -> Unit
                HomeButtonAction.OPEN_SEARCH -> {
                    focusSearchNonce++
                    pagerState.animateScrollToPage(1)
                }
                HomeButtonAction.OPEN_BRIEFING -> {
                    if (prefs.aiFeaturesEnabled && prefs.aiDailyBriefing && graph.aiRuntime.isInferenceReady) {
                        val coverLocked = graph.layouts.coverTiles.value.any { it.kind == TileKind.DailyBriefing && it.biometricLocked }
                        val innerLocked = graph.layouts.innerTiles.value.any { it.kind == TileKind.DailyBriefing && it.biometricLocked }
                        if (coverLocked || innerLocked) {
                            graph.biometrics.authenticate(context, "Unlock Daily Briefing", onSuccess = {
                                overlay = ActiveOverlay.MiniHub(MetroMiniHubType.BRIEFING)
                            })
                        } else {
                            overlay = ActiveOverlay.MiniHub(MetroMiniHubType.BRIEFING)
                        }
                    }
                }
            }
        }
    }

    // Clear edit mode, collapse folders, and re-lock biometric folders if posture flips OR activity stops!
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        editMode = false
        selectedEditTileId = null
        if (expandedFolderId != null) {
            graph.biometrics.lockAllFolders()
            expandedFolderId = null
        }
    }
    LaunchedEffect(posture) {
        editMode = false
        selectedEditTileId = null
        if (expandedFolderId != null) {
            graph.biometrics.lockAllFolders()
            expandedFolderId = null
        }
    }

    fun launchGuardedApp(key: AppKey, fallback: () -> Unit) {
        val pkg = key.value.substringBefore('/')
        val locked = key in graph.lockedAppKeys.value || pkg in graph.lockedPackages.value
        val doLaunch = {
            if (!graph.catalog.launch(key)) fallback()
        }
        if (locked) {
            graph.biometrics.authenticate(context, "Unlock private app", onSuccess = { doLaunch() })
        } else {
            doLaunch()
        }
    }

    fun launchFullHubApp(hub: MetroMiniHubType) {
        when (hub) {
            MetroMiniHubType.PEOPLE -> {
                val fallback = {
                    val contactsIntent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
                    if (!graph.actions.start(contactsIntent)) {
                        graph.actions.start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS))
                    }
                    Unit
                }
                val prefKey = prefs.preferredPeopleAppKey
                if (prefKey.isNotEmpty()) launchGuardedApp(AppKey(prefKey), fallback) else fallback()
            }
            MetroMiniHubType.CALENDAR -> {
                val fallback = {
                    val builder = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
                    android.content.ContentUris.appendId(builder, System.currentTimeMillis())
                    if (!graph.actions.start(Intent(Intent.ACTION_VIEW).setData(builder.build()))) {
                        graph.actions.start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR))
                    }
                    Unit
                }
                val prefKey = prefs.preferredCalendarAppKey
                if (prefKey.isNotEmpty()) launchGuardedApp(AppKey(prefKey), fallback) else fallback()
            }
            MetroMiniHubType.MUSIC -> {
                val fallback = {
                    val activePkg = graph.nowPlayingState.value?.packageName
                    val openActive = {
                        if (!graph.nowPlaying.open()) {
                            graph.actions.start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC))
                        }
                        Unit
                    }
                    if (activePkg != null && activePkg in graph.lockedPackages.value) {
                        graph.biometrics.authenticate(context, "Unlock music app", onSuccess = { openActive() })
                    } else {
                        openActive()
                    }
                }
                val prefKey = prefs.preferredMusicAppKey
                if (prefKey.isNotEmpty()) launchGuardedApp(AppKey(prefKey), fallback) else fallback()
            }
            MetroMiniHubType.WEATHER -> {
                val fallback = {
                    val q = Uri.encode("weather ${prefs.weatherCity}")
                    graph.actions.start(Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$q".toUri()))
                    Unit
                }
                val prefKey = prefs.preferredWeatherAppKey
                if (prefKey.isNotEmpty()) launchGuardedApp(AppKey(prefKey), fallback) else fallback()
            }
            MetroMiniHubType.BRIEFING -> Unit
        }
    }

    MetroPhoneTheme(
        lightTheme = effectiveLightTheme,
        accent = accentColor,
        headerEra = prefs.headerEra,
    ) {
        CompositionLocalProvider(
            LocalCutoutWallpaper provides cutoutState,
            LocalTurnstile provides turnstile,
        ) {
            val rootBackdrop = when {
                showSystemWallpaperWindow -> Color.Transparent
                effectiveLightTheme -> Color.White
                else -> Color.Black
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(rootBackdrop)
                    .onSizeChanged { sz ->
                        if (sz.width > 0) rootW = sz.width
                        if (sz.height > 0) rootH = sz.height
                    },
            ) {
                if (showSystemWallpaperWindow && prefs.wallpaperDim > 0.01f) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = prefs.wallpaperDim)))
                }
                if (prefs.wallpaperStyle == WallpaperStyle.W10M_FULL_TRANSLUCENT && wallpaperBmp != null) {
                    FullStartWallpaperLayer(cutoutState, Modifier.fillMaxSize())
                }

                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    userScrollEnabled = !editMode && !localModalOpen && effectiveOverlay == ActiveOverlay.None && pendingClonePeer == null && pendingPinRequest == null,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    if (page == 0) {
                        StartScreen(
                            posture = posture,
                            columns = columns,
                            prefs = prefs,
                            activeFocus = activeFocus,
                            scrollState = startScrollState,
                            overlayOpen = effectiveOverlay != ActiveOverlay.None || pendingClonePeer != null || pendingPinRequest != null || pagerState.currentPage != 0,
                            dismissModalsNonce = dismissLocalModalsNonce,
                            onModalOpenChanged = { localModalOpen = it },
                            onSwitchToHandheld = onSwitchToHandheld,
                            controllerConnected = controllerConnected,
                            controllerBannerText = controllerBannerText,
                            onAcceptControllerBanner = onAcceptControllerBanner,
                            onDismissControllerBanner = onDismissControllerBanner,
                            editMode = editMode,
                            selectedEditTileId = selectedEditTileId,
                            expandedFolderId = expandedFolderId,
                            onEnterEditMode = { tileId ->
                                if (expandedFolderId != null) {
                                    expandedFolderId?.let { graph.biometrics.lockFolder(it) }
                                    expandedFolderId = null
                                }
                                editMode = true
                                selectedEditTileId = tileId
                            },
                            onExitEditMode = {
                                editMode = false
                                selectedEditTileId = null
                            },
                            onSelectEditTile = { selectedEditTileId = it },
                            onToggleFolder = { expandedFolderId = it },
                            onOpenAllApps = {
                                scope.launch { pagerState.animateScrollToPage(1) }
                            },
                            onOpenSearch = {
                                focusSearchNonce++
                                scope.launch { pagerState.animateScrollToPage(1) }
                            },
                            onOpenAddSheet = { overlay = ActiveOverlay.AddTile },
                            onOpenSettings = { pivot -> overlay = ActiveOverlay.Settings(pivot) },
                            onPickTileImage = { tileId -> onPickTileImage(posture, tileId) },
                            onLaunchSystemKind = { kind ->
                                when (kind) {
                                    TileKind.PeopleHub -> overlay = ActiveOverlay.MiniHub(MetroMiniHubType.PEOPLE)
                                    TileKind.Weather -> overlay = ActiveOverlay.MiniHub(MetroMiniHubType.WEATHER)
                                    TileKind.Calendar -> overlay = ActiveOverlay.MiniHub(MetroMiniHubType.CALENDAR)
                                    TileKind.Music -> overlay = ActiveOverlay.MiniHub(MetroMiniHubType.MUSIC)
                                    TileKind.DailyBriefing -> overlay = ActiveOverlay.MiniHub(MetroMiniHubType.BRIEFING)
                                    TileKind.Photos -> {
                                        val gal = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
                                        val ok = graph.actions.start(gal) ||
                                            graph.actions.start(Intent(Intent.ACTION_VIEW).setType("image/*"))
                                        if (!ok) onShowToast("No gallery app found on this device.")
                                    }
                                    TileKind.ClockBattery -> {
                                        if (!graph.actions.start(Intent(AlarmClock.ACTION_SHOW_ALARMS))) {
                                            graph.actions.openAndroidSettings()
                                        }
                                    }
                                    else -> Unit
                                }
                            },
                            onOpenFullHubApp = { kind ->
                                when (kind) {
                                    TileKind.PeopleHub -> launchFullHubApp(MetroMiniHubType.PEOPLE)
                                    TileKind.Weather -> launchFullHubApp(MetroMiniHubType.WEATHER)
                                    TileKind.Calendar -> launchFullHubApp(MetroMiniHubType.CALENDAR)
                                    TileKind.Music -> launchFullHubApp(MetroMiniHubType.MUSIC)
                                    else -> Unit
                                }
                            },
                        )
                    } else {
                        AllAppsScreen(
                            posture = posture,
                            prefs = prefs,
                            isActivePage = pagerState.currentPage == 1 && effectiveOverlay == ActiveOverlay.None,
                            focusSearchNonce = focusSearchNonce,
                            dismissModalsNonce = dismissLocalModalsNonce,
                            onModalOpenChanged = { localModalOpen = it },
                            onPinnedReturnToStart = { scope.launch { pagerState.animateScrollToPage(0) } },
                            onOpenSettings = { overlay = ActiveOverlay.Settings(0) },
                            onSwitchToHandheld = onSwitchToHandheld,
                        )
                    }
                }

                // Active Full-Screen Metro Overlays with a background touch-catching SIBLING (never an ancestor!) so
                // ZERO taps/drags bleed through underneath while real finger micro-moves NEVER cancel child clicks!
                if (effectiveOverlay != ActiveOverlay.None) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .predictiveBackTurnstile { backScrubFraction },
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            ev.changes.forEach { it.consume() }
                                        }
                                    }
                                },
                        )
                        when (val ov = effectiveOverlay) {
                            ActiveOverlay.None -> Unit
                            ActiveOverlay.SetupWizard -> {
                                SetupWizardScreen(
                                    prefs = prefs,
                                    onPickWallpaper = { onPickWallpaper(posture) },
                                    onRequestPermission = onRequestPermission,
                                    onRequestPhotoPermissions = onRequestPhotoPermissions,
                                    onFinish = {
                                        dismissedFirstRunWizard = true
                                        overlay = ActiveOverlay.None
                                        scope.launch { graph.settings.update { it.copy(onboardingCompleted = true) } }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            is ActiveOverlay.Settings -> {
                                PhoneSettingsScreen(
                                    prefs = prefs,
                                    posture = posture,
                                    initialPivot = ov.initialPivot,
                                    onClose = { overlay = ActiveOverlay.None },
                                    onPickWallpaper = onPickWallpaper,
                                    onAdjustWallpaper = { target -> overlay = ActiveOverlay.AdjustWallpaper(target) },
                                    onExportJsonBackup = onExportJsonBackup,
                                    onImportJsonBackup = onImportJsonBackup,
                                    onRequestPermission = onRequestPermission,
                                    onRequestPhotoPermissions = onRequestPhotoPermissions,
                                    onLaunchSetupGuide = { overlay = ActiveOverlay.SetupWizard },
                                    onImportLocalAiModel = onImportLocalAiModel,
                                    onOpenExperienceMode = onOpenExperienceMode?.let { openMode ->
                                        {
                                            overlay = ActiveOverlay.None
                                            openMode()
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            is ActiveOverlay.AdjustWallpaper -> {
                                WallpaperAdjustOverlay(
                                    prefs = prefs,
                                    targetPosture = ov.targetPosture,
                                    onPickAnother = onPickWallpaper,
                                    onClose = { overlay = ActiveOverlay.None },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            ActiveOverlay.AddTile -> {
                                AddTileAndWidgetSheet(
                                    prefs = prefs,
                                    posture = posture,
                                    onClose = { overlay = ActiveOverlay.None },
                                    onPinNativeTile = { kind, span ->
                                        scope.launch { graph.layouts.pinTile(posture, kind, span) }
                                    },
                                    onPickWidgetCandidate = { cand ->
                                        onStartWidgetPick(cand, posture) { overlay = ActiveOverlay.None }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            is ActiveOverlay.MiniHub -> {
                                MetroMiniHubOverlay(
                                    hubType = ov.type,
                                    prefs = prefs,
                                    onClose = { overlay = ActiveOverlay.None },
                                    onOpenFullApp = { hub ->
                                        overlay = ActiveOverlay.None
                                        launchFullHubApp(hub)
                                    },
                                    onRequestPermission = onRequestPermission,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }

                // Explicit User Confirmation Modal for incoming `metrostart://clone` deep links!
                if (pendingClonePeer != null) {
                    val scheme = LocalPhoneColors.current
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(scheme.scrim)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismissPendingClone,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth(0.88f)
                                .background(scheme.surface)
                                .border(2.dp, scheme.accent)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                )
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            BasicText("clone start layout?", style = PhoneType.FolderTitle.copy(color = scheme.textPrimary))
                            BasicText(
                                text = "Import Cover & Inner Start tiles, theme, and wallpaper from local Wi-Fi peer ${pendingClonePeer.displayHostPort}? This will replace your current layout.",
                                style = PhoneType.Body.copy(color = scheme.textSecondary),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetroOutlineChip("cancel", selected = false, onClick = onDismissPendingClone)
                                MetroOutlineChip("clone now", selected = true, onClick = { onConfirmPendingClone(pendingClonePeer) })
                            }
                        }
                    }
                }
                // Explicit User Confirmation Modal for Android Pin-to-Home requests (PWAs, Shortcuts, Widgets)!
                if (pendingPinRequest != null && pendingPinRequest.isValid) {
                    val scheme = LocalPhoneColors.current
                    val isWidgetPin = pendingPinRequest.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET
                    val itemTitle = if (isWidgetPin) {
                        runCatching { pendingPinRequest.getAppWidgetProviderInfo(context)?.loadLabel(context.packageManager) }
                            .getOrNull()?.trim().orEmpty().ifEmpty { "App Widget" }
                    } else {
                        val sc = pendingPinRequest.shortcutInfo
                        (sc?.shortLabel ?: sc?.longLabel)?.toString()?.trim().orEmpty().ifEmpty { "Shortcut" }
                    }
                    val itemSource = if (isWidgetPin) {
                        pendingPinRequest.getAppWidgetProviderInfo(context)?.provider?.packageName.orEmpty()
                    } else {
                        pendingPinRequest.shortcutInfo?.`package`.orEmpty()
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(scheme.scrim)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onDismissPinRequest,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth(0.88f)
                                .background(scheme.surface)
                                .border(2.dp, scheme.accent)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                )
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            BasicText(
                                text = if (isWidgetPin) "pin widget to start?" else "pin shortcut to start?",
                                style = PhoneType.FolderTitle.copy(color = scheme.textPrimary),
                            )
                            BasicText(
                                text = "Add \"$itemTitle\"" + (if (itemSource.isNotEmpty()) " ($itemSource)" else "") + " to your Metro Start screen?",
                                style = PhoneType.Body.copy(color = scheme.textSecondary),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetroOutlineChip("cancel", selected = false, onClick = onDismissPinRequest)
                                MetroOutlineChip("pin tile", selected = true, onClick = { onAcceptPinRequest(pendingPinRequest, posture) })
                            }
                        }
                    }
                }
            }
        }
    }
}
