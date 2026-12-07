package app.metro.launcher.ui.guide

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.data.media.hasVisualMediaAccess
import app.metro.launcher.data.media.visualMediaPermissions
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.MetroFlyout
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val FOLDER = "Pictures/Metro/Backgrounds"
private val PERMISSIONS = visualMediaPermissions(includeVideo = false)

/**
 * D-pad grid of thumbnails from [FOLDER]. Requests READ_MEDIA_IMAGES (and READ_MEDIA_VISUAL_USER_SELECTED on API 34+)
 * on first open. A imports the image as the background and closes the overlay.
 */
@Composable
fun BackgroundBrowser(visible: Boolean = true, onEvent: (NavEvent) -> Unit) {
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resume = rememberResumeTick()
    val inspection = LocalInspectionMode.current

    var granted by remember { mutableStateOf(inspection || context.hasVisualMediaAccess(includeVideo = false)) }
    // Android stops showing the dialog after repeated denials ("don't ask again"): the request then returns denied at
    // once with no rationale, and only the app's settings page can grant it.
    var blocked by rememberSaveable { mutableStateOf(false) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val ok = context.hasVisualMediaAccess(includeVideo = false)
        granted = ok
        blocked = !ok && context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.READ_MEDIA_IMAGES) == false
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(resume) {
        // The user may have granted or revoked it in Settings while away.
        if (!inspection) granted = context.hasVisualMediaAccess(includeVideo = false)
    }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            requestPermission.launch(PERMISSIONS)
        }
    }

    val images by produceState<List<Uri>?>(null, granted) {
        value = if (granted) graph.backgrounds.listFolder() else emptyList()
    }

    MetroFlyout(title = "Choose background", visible = visible, onDismiss = { onEvent(NavEvent.CloseOverlay) }) {
        val list = images
        when {
            !granted -> {
                FlyoutNote(
                    if (blocked) "Photo access is turned off for Metro. Allow it under Permissions in the app's settings."
                    else "Metro needs access to your photos to list the images in $FOLDER.",
                )
                // One call site for both actions, so the focused row keeps focus when the request turns out blocked.
                FlyoutItem(MetroIcons.Image, if (blocked) "Open app settings" else "Allow access to photos") {
                    if (blocked) openAppDetails(context) else requestPermission.launch(PERMISSIONS)
                }
            }

            list == null -> FocusCell(Modifier.fillMaxWidth(), onConfirm = {}) {
                FlyoutNote("Loading…")
            }

            // The list loads after the flyout's entry focus request, which found nothing focusable here and left focus
            // on the launcher settings flyout below: pull it in once there is something to focus.
            else -> {
                val arrival = remember { FocusRequester() }
                val inputModes = LocalInputModeManager.current
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    inputModes.requestInputMode(InputMode.Keyboard)
                    FocusQuiet.hush()
                    runCatching { arrival.requestFocus(FocusDirection.Enter) }
                }
                Column(Modifier.focusRequester(arrival).focusGroup()) {
                    if (list.isEmpty()) {
                        val partialOnly = Build.VERSION.SDK_INT >= 34 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED
                        FlyoutNote(
                            if (partialOnly) "No selected images are in $FOLDER. Pick more photos or grant full access."
                            else "No images found. Put images in $FOLDER on this device, then open this again.",
                        )
                        if (partialOnly) {
                            FlyoutItem(MetroIcons.Image, "Select more photos") { requestPermission.launch(PERMISSIONS) }
                        }
                        FlyoutItem(MetroIcons.Previous, "Back") { onEvent(NavEvent.CloseOverlay) }
                    } else {
                        Column(
                            Modifier.padding(horizontal = Metro.Dimens.MenuInset, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            list.chunked(COLUMNS).forEach { rowUris ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowUris.forEach { uri ->
                                        Thumbnail(uri, Modifier.weight(1f)) {
                                            scope.launch {
                                                // A chosen photo is meant to be seen: OLED black would hide it.
                                                if (graph.backgrounds.import(uri)) graph.settings.update { it.copy(oled = false) }
                                                onEvent(NavEvent.CloseOverlay)
                                            }
                                        }
                                    }
                                    // Keep the last row's cells the same width as the others.
                                    repeat(COLUMNS - rowUris.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val COLUMNS = 2

private fun openAppDetails(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Composable
private fun Thumbnail(uri: Uri, modifier: Modifier, onConfirm: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { resolver.loadThumbnail(uri, Size(480, 270), null).asImageBitmap() }.getOrNull()
        }
    }
    FocusCell(modifier.height(150.dp).background(Color(0x1AFFFFFF)), onConfirm = onConfirm) {
        val b = bitmap
        if (b != null) Image(b, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun BackgroundBrowserPreview() = PreviewHost { BackgroundBrowser {} }
