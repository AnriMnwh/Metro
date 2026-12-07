package app.metro.launcher.ui.guide

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.LocalView
import app.metro.launcher.core.PadAction
import app.metro.launcher.input.padInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutSection
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Longest profile name kept; the chrome chip and the Activity tile have room for about this much. */
private const val MAX_NAME = 24

/** The local profile: picture (or monogram) preview, the name field, and choosing or removing the picture. */
@Composable
internal fun ProfilePage(prefs: LauncherPrefs, update: (transform: (LauncherPrefs) -> LauncherPrefs) -> Unit) {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val inspection = LocalInspectionMode.current
    val pictureFile = graph.profile.pictureFile
    val picture by produceState<ImageBitmap?>(null, prefs.profilePictureVersion) {
        value = if (inspection) null else withContext(Dispatchers.IO) {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            runCatching { pictureFile.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path, opts)?.asImageBitmap() } }.getOrNull()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { graph.profile.importPicture(uri) }
    }

    Row(
        Modifier.padding(start = Metro.Dimens.MenuInset, end = Metro.Dimens.MenuInset, top = 8.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfilePicture(prefs.profileName, picture)
        Spacer(Modifier.width(24.dp))
        BasicText(
            text = prefs.profileName,
            style = Metro.Type.HeroCaption,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }

    FlyoutSection("Name")
    NameField(prefs.profileName) { name -> update { it.copy(profileName = name) } }

    FlyoutSection("Picture")
    FlyoutItem(MetroIcons.Image, if (picture == null) "Choose picture" else "Change picture") {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    if (picture != null) {
        FlyoutItem(MetroIcons.Trash, "Remove picture") { scope.launch { graph.profile.clearPicture() } }
    }
}

/** The picture, or the name's first letter on the accent. */
@Composable
private fun ProfilePicture(name: String, picture: ImageBitmap?) {
    val accent = LocalAccent.current
    Box(Modifier.size(PICTURE).background(accent), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            BasicText(
                text = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "",
                style = Metro.Type.Numeral.copy(color = app.metro.launcher.ui.components.contentOnAccent(accent)),
            )
        }
    }
}

/**
 * A row holding a text field for the name, driven by controller or touch. A tap on the row starts editing with the
 * system keyboard (Gboard cannot be operated with the D-pad on the RP6, docs/DEVICE.md); A from the controller opens
 * [NameKeys], an on-page character grid, instead. Enter, the keyboard's Done, the grid's Done, B / Back (which first
 * closes the keyboard; closing it commits), or moving focus away commits the trimmed name; an empty name keeps the
 * old one. A inside the field reopens a keyboard the user closed some other way.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameField(name: String, onCommit: (String) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val commit by rememberUpdatedState(onCommit)
    var editing by remember { mutableStateOf(false) }
    var padEditing by remember { mutableStateOf(false) }
    var text by remember(name) { mutableStateOf(TextFieldValue(name, TextRange(name.length))) }
    val row = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val firstKey = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    var keyboardSeen by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible

    fun finish(refocusRow: Boolean) {
        if (!editing && !padEditing) return
        val wasIme = editing
        editing = false
        padEditing = false
        keyboardSeen = false
        val trimmed = text.text.trim().take(MAX_NAME)
        if (trimmed.isNotEmpty() && trimmed != name) commit(trimmed) else text = TextFieldValue(name, TextRange(name.length))
        if (wasIme) keyboard?.hide()
        if (refocusRow) runCatching { row.requestFocus() }
    }

    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        withFrameNanos { }
        text = text.copy(selection = TextRange(text.text.length))
        runCatching { field.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(padEditing) {
        if (!padEditing) return@LaunchedEffect
        withFrameNanos { }
        runCatching { firstKey.requestFocus() }
    }
    // The keyboard closing (Back while it is open never reaches the app) ends the edit.
    LaunchedEffect(imeVisible, editing) {
        if (!editing) return@LaunchedEffect
        if (imeVisible) keyboardSeen = true else if (keyboardSeen) finish(refocusRow = true)
    }

    Box(
        Modifier
            .padding(horizontal = Metro.Dimens.MenuInset)
            .fillMaxWidth()
            .height(Metro.Dimens.MenuRowHeight)
            .then(
                rememberMetroInput(
                    // A tap puts the window in touch mode before the click; a controller press takes it out.
                    onClick = { if (view.isInTouchMode) editing = true else padEditing = true },
                    focusRequester = row,
                    frame = FrameStyle.Inside,
                    pressScale = false,
                ),
            )
            .background(if (editing || padEditing) Metro.Colors.TextPrimary else Metro.Colors.RowFill),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { v -> text = if (v.text.length <= MAX_NAME) v else text },
            readOnly = !editing,
            singleLine = true,
            textStyle = Metro.Type.MenuLabel.copy(
                color = if (editing || padEditing) Metro.Colors.Background else Metro.Colors.TextPrimary,
            ),
            cursorBrush = SolidColor(Metro.Colors.Background),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { finish(refocusRow = true) }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .focusRequester(field)
                .focusProperties { canFocus = editing }
                .onFocusChanged {
                    if (fieldFocused && !it.isFocused) finish(refocusRow = false)
                    fieldFocused = it.isFocused
                }
                .onPreviewKeyEvent { e ->
                    val native = e.nativeKeyEvent
                    when (native.keyCode) {
                        NativeKeyEvent.KEYCODE_ENTER, NativeKeyEvent.KEYCODE_NUMPAD_ENTER, NativeKeyEvent.KEYCODE_ESCAPE,
                        NativeKeyEvent.KEYCODE_BACK, NativeKeyEvent.KEYCODE_BUTTON_B,
                        -> {
                            if (native.action == NativeKeyEvent.ACTION_UP) finish(refocusRow = true)
                            true
                        }
                        NativeKeyEvent.KEYCODE_BUTTON_A, NativeKeyEvent.KEYCODE_DPAD_CENTER -> {
                            if (native.action == NativeKeyEvent.ACTION_UP) keyboard?.show()
                            true
                        }
                        else -> false
                    }
                },
        )
    }
    if (padEditing) {
        NameKeys(
            firstKey = firstKey,
            onKey = { key ->
                val current = text.text
                val next = when (key) {
                    KEY_DELETE -> current.dropLast(1)
                    KEY_SPACE -> if (current.isEmpty() || current.endsWith(' ')) current else "$current "
                    // Word capitals, as the system keyboard's KeyboardCapitalization.Words.
                    else -> if (current.isEmpty() || current.endsWith(' ')) current + key else current + key.lowercase()
                }.take(MAX_NAME)
                text = TextFieldValue(next, TextRange(next.length))
            },
            onDone = { finish(refocusRow = true) },
        )
    }
}

private const val KEY_SPACE = "Space"
private const val KEY_DELETE = "Delete"
private const val KEY_DONE = "Done"

/** Four rows of nine characters, then Space, Delete and Done three cells wide each. */
private const val KEY_COLUMNS = 9
private val KEY_ROWS: List<List<String>> =
    (('A'..'Z') + ('0'..'9')).map { it.toString() }.chunked(KEY_COLUMNS) + listOf(listOf(KEY_SPACE, KEY_DELETE, KEY_DONE))
private val KEY_GAP = 4.dp

/**
 * The controller path for the name: a grid of A–Z, 0–9, Space, Delete and Done built from [FocusCell]. X deletes,
 * B finishes like Done; focus leaving the grid finishes too.
 */
@Composable
private fun NameKeys(firstKey: FocusRequester, onKey: (String) -> Unit, onDone: () -> Unit) {
    val done by rememberUpdatedState(onDone)
    var hadFocus by remember { mutableStateOf(false) }
    BoxWithConstraints(
        Modifier
            .padding(start = Metro.Dimens.MenuInset, end = Metro.Dimens.MenuInset, top = 8.dp)
            .fillMaxWidth()
            .onFocusChanged {
                if (hadFocus && !it.hasFocus) done()
                hadFocus = it.hasFocus
            }
            .padInput { action ->
                when (action) {
                    PadAction.BACK -> { done(); true }
                    PadAction.X -> { onKey(KEY_DELETE); true }
                    else -> false
                }
            }
            .focusProperties { onExit = { if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange() } }
            .focusGroup(),
    ) {
        val cell = (maxWidth - KEY_GAP * (KEY_COLUMNS - 1)) / KEY_COLUMNS
        val wideCell = cell * 3 + KEY_GAP * 2
        Column(verticalArrangement = Arrangement.spacedBy(KEY_GAP)) {
            KEY_ROWS.forEachIndexed { rowIndex, keys ->
                Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                    keys.forEachIndexed { i, key ->
                        FocusCell(
                            Modifier.height(cell).width(if (key.length > 1) wideCell else cell).background(Metro.Colors.RowFill),
                            focusRequester = if (rowIndex == 0 && i == 0) firstKey else null,
                            onConfirm = { if (key == KEY_DONE) done() else onKey(key) },
                        ) {
                            BasicText(
                                key,
                                style = Metro.Type.MenuLabel,
                                maxLines = 1,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val PICTURE = 160.dp

@Preview(widthDp = 960, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun ProfilePagePreview() = PreviewHost { LauncherSettingsFlyoutAt(SettingsPage.PROFILE) {} }
