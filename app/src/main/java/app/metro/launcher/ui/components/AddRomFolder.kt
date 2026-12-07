package app.metro.launcher.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.metro.launcher.core.LocalAppGraph
import kotlinx.coroutines.launch

/**
 * "Add folder…": the system folder picker ([ActivityResultContracts.OpenDocumentTree]) starting at the library's
 * `initialFolderUri()`, then `addRoot`. [onDone] gets the result; a cancelled picker reports nothing. The picker runs
 * through the activity result registry, so MainActivity keeps DEEP sleep off while it is open and its result is not
 * dropped. Follows the photo picker pattern in LauncherSettingsFlyout.
 */
@Composable
fun rememberAddRomFolder(onDone: (Boolean) -> Unit = {}): () -> Unit {
    val scope = rememberCoroutineScope()
    val done = rememberUpdatedState(onDone)
    // Read through the graph at launch time: the getter is RomLibrary.Off while the feature is off.
    val roms = rememberUpdatedState(LocalAppGraph.current.roms)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch { done.value(roms.value.addRoot(uri)) }
    }
    return remember(picker) {
        { picker.launch(roms.value.initialFolderUri()) }
    }
}
