package app.metro.launcher.ui.online

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.ContentArea
import app.metro.launcher.core.ContentRepository
import app.metro.launcher.core.ContentSource
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.MAX_SOURCES
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.SourceKind
import app.metro.launcher.core.UiSound
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutItem
import app.metro.launcher.ui.components.FlyoutSection
import app.metro.launcher.ui.components.FlyoutToggle
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.dashboard.PLAY_STORE_PACKAGE
import app.metro.launcher.ui.guide.FlyoutNote
import app.metro.launcher.ui.guide.FocusRefuge
import app.metro.launcher.ui.theme.Metro
import kotlinx.coroutines.launch

internal enum class SourcesSubPage { MAIN, MY_STORES, ADD_SOURCE }

private val KNOWN_STORE_PACKAGES = setOf(
    "dev.imranr.obtainium",
    "dev.imranr.obtainium.fdroid",
    "org.fdroid.fdroid",
    "com.aurora.store",
    "com.looker.droidify",
    "com.epicgames.portal",
    "com.valvesoftware.android.steam.community",
    "com.microsoft.xboxone.smartglass",
    "com.sec.android.app.samsungapps",
    "com.amazon.venezia",
)

private val ADDABLE_KINDS = listOf(
    SourceKind.YOUTUBE to "YouTube",
    SourceKind.RSS to "RSS",
    SourceKind.FDROID to "F-Droid",
    SourceKind.ITCH to "itch.io",
)

/**
 * Stores & feeds management:
 * - Pick installed apps to show under "My stores" in the Store pane.
 * - Add YouTube channels (`@handle`, channel URL, or UC… ID) or RSS / F-Droid / itch.io feeds right on-device.
 * - Toggle or remove feeds, or jump to "Set up from phone" for bulk edits.
 */
@Composable
internal fun SourcesPage(
    content: ContentRepository,
    prefs: LauncherPrefs,
    update: (transform: (LauncherPrefs) -> LauncherPrefs) -> Unit,
    storeOn: Boolean,
    newsOn: Boolean,
    onLan: (() -> Unit)?,
    subPage: SourcesSubPage,
    onSubPage: (SourcesSubPage) -> Unit,
    removing: ContentSource?,
    onRemoving: (ContentSource?) -> Unit,
) {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val sources by content.sources.collectAsStateWithLifecycle()
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val cancel = remember { FocusRequester() }
    val list = remember { FocusRequester() }
    val last = remember { arrayOf<Any?>(null) }

    fun change(transform: (List<ContentSource>) -> List<ContentSource>) {
        scope.launch { content.setSources(transform(content.loadedSources())) }
    }

    val modeKey: Any = removing ?: subPage
    LaunchedEffect(modeKey) {
        val back = last[0]
        last[0] = modeKey
        if (modeKey == SourcesSubPage.MAIN && back == null) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching {
            if (removing != null) cancel.requestFocus() else list.requestFocus(FocusDirection.Enter)
        }
    }

    if (removing != null) {
        FlyoutNote("Remove ${removing.title}? You can add it again anytime.")
        FlyoutItem(MetroIcons.Trash, "Remove") {
            change { all -> all.filter { it.id != removing.id } }
            onRemoving(null)
        }
        Box(Modifier.focusRequester(cancel)) {
            FlyoutItem(MetroIcons.Previous, "Cancel") { onRemoving(null) }
        }
        return
    }

    val shown = sources.filter { (it.kind.area == ContentArea.STORE && storeOn) || (it.kind.area == ContentArea.WHATS_ON && newsOn) }
    val customSources = shown.filter { !it.builtIn }
    val availableKinds = remember(storeOn, newsOn) {
        ADDABLE_KINDS.filter { (k, _) -> (k.area == ContentArea.STORE && storeOn) || (k.area == ContentArea.WHATS_ON && newsOn) }
    }

    Column(Modifier.focusRequester(list).focusGroup()) {
        when (subPage) {
            SourcesSubPage.MY_STORES -> MyStoresSubPage(
                apps = apps,
                selected = prefs.storeApps,
                onToggle = { pkg, on ->
                    update { p -> p.copy(storeApps = if (on) p.storeApps + pkg else p.storeApps - pkg) }
                },
                onBack = { onSubPage(SourcesSubPage.MAIN) },
            )
            SourcesSubPage.ADD_SOURCE -> AddSourceSubPage(
                kinds = availableKinds,
                onAdd = { kind, title, input ->
                    val existing = content.loadedSources()
                    if (existing.size >= MAX_SOURCES) {
                        "You can have at most $MAX_SOURCES feeds. Remove one first."
                    } else {
                        val res = content.resolveSource(kind, title, input)
                        res.fold(
                            onSuccess = { src ->
                                content.setSources(existing + src)
                                onSubPage(SourcesSubPage.MAIN)
                                null
                            },
                            onFailure = { it.message ?: "Couldn't add feed." },
                        )
                    }
                },
                onCancel = { onSubPage(SourcesSubPage.MAIN) },
            )
            SourcesSubPage.MAIN -> FocusRefuge(shown.size + 4) {
                FlyoutSection("Stores")
                val storeSummary = if (prefs.storeApps.isEmpty()) "None selected" else "${prefs.storeApps.size} selected"
                FlyoutItem(MetroIcons.Store, "My store apps", storeSummary) { onSubPage(SourcesSubPage.MY_STORES) }
                FlyoutNote("Pin apps like Obtainium, F-Droid, Aurora, or Steam to your Store pane.")

                if (availableKinds.isNotEmpty()) {
                    FlyoutSection("Add feeds")
                    FlyoutItem(MetroIcons.Download, "Add feed or YouTube channel") {
                        onSubPage(SourcesSubPage.ADD_SOURCE)
                    }
                    if (onLan != null) {
                        FlyoutItem(MetroIcons.Phone, "Set up from phone", onLan)
                        FlyoutNote("Or use your phone's browser to add multiple feeds or your SteamGridDB key.")
                    }
                } else if (onLan != null) {
                    FlyoutSection("Setup")
                    FlyoutItem(MetroIcons.Phone, "Set up from phone", onLan)
                }

                if (customSources.isNotEmpty()) {
                    FlyoutNote("Press X on a feed you added to remove it.")
                }

                for (area in ContentArea.entries) {
                    val on = if (area == ContentArea.STORE) storeOn else newsOn
                    if (!on) continue
                    FlyoutSection(if (area == ContentArea.STORE) "Store feeds" else "What's on")
                    val rows = shown.filter { it.kind.area == area }
                    if (rows.isEmpty()) FlyoutNote("No sources.")
                    rows.forEach { source ->
                        key(source.id) {
                            Box(
                                Modifier.padInput { action ->
                                    if (action == PadAction.X && !source.builtIn) {
                                        graph.sounds.play(UiSound.SELECT)
                                        onRemoving(source)
                                        true
                                    } else {
                                        false
                                    }
                                },
                            ) {
                                FlyoutToggle(source.title, source.on) { checked ->
                                    change { all -> all.map { if (it.id == source.id) it.copy(on = checked) else it } }
                                }
                            }
                        }
                    }
                }

                if (customSources.isNotEmpty()) {
                    FlyoutSection("Remove custom feeds")
                    customSources.forEach { source ->
                        key("rm-${source.id}") {
                            FlyoutItem(MetroIcons.Trash, "Remove ${source.title}") { onRemoving(source) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MyStoresSubPage(
    apps: List<app.metro.launcher.core.AppEntry>,
    selected: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    // Keep the initial sort order stable while toggling so rows don't jump under D-pad focus.
    val initialSelected = remember { selected }
    val candidates = remember(apps, initialSelected) {
        apps.filter { it.rom == null && it.packageName != PLAY_STORE_PACKAGE }
            .distinctBy { it.packageName }
            .sortedWith(
                compareByDescending<app.metro.launcher.core.AppEntry> { it.packageName in initialSelected }
                    .thenByDescending { it.packageName in KNOWN_STORE_PACKAGES }
                    .thenBy { it.label.lowercase() },
            )
    }
    FlyoutItem(MetroIcons.Previous, "Done") { onBack() }
    FlyoutNote("Selected apps appear under \"My stores\" on the Store pane.")
    candidates.forEach { app ->
        key(app.packageName) {
            val isOn = app.packageName in selected
            FlyoutToggle(app.label, isOn) { checked -> onToggle(app.packageName, checked) }
        }
    }
}

@Composable
private fun AddSourceSubPage(
    kinds: List<Pair<SourceKind, String>>,
    onAdd: suspend (SourceKind, String, String) -> String?,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var kind by remember(kinds) { mutableStateOf(kinds.firstOrNull()?.first ?: SourceKind.YOUTUBE) }
    var address by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.imePadding()) {
        if (kinds.size > 1) {
            FlyoutChoice("Type", kinds, selected = kind) { kind = it }
        }
        FlyoutNote(
            if (kind == SourceKind.YOUTUBE) "Enter a @handle, youtube.com/@name, or UC… channel ID."
            else "Enter an https:// feed or repo address.",
        )
        SourceInputField(
            value = address,
            onValueChange = { address = it; error = null },
            placeholder = if (kind == SourceKind.YOUTUBE) "@RetroGameCorps" else "https://example.com/feed.xml",
            keyboardType = if (kind == SourceKind.YOUTUBE) KeyboardType.Text else KeyboardType.Uri,
        )
        FlyoutNote("Title (optional — auto-filled if left blank)")
        SourceInputField(
            value = title,
            onValueChange = { title = it },
            placeholder = "Channel or feed name",
            keyboardType = KeyboardType.Text,
        )
        error?.let { FlyoutNote(it) }
        FlyoutItem(MetroIcons.Download, if (busy) "Adding…" else "Add") {
            if (busy) return@FlyoutItem
            busy = true
            error = null
            scope.launch {
                val err = onAdd(kind, title, address)
                busy = false
                if (err != null) error = err
            }
        }
        FlyoutItem(MetroIcons.Previous, "Cancel") { onCancel() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    var keyboardSeen by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (text.text != value && !editing) {
        text = TextFieldValue(value, TextRange(value.length))
    }
    val row = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val imeVisible = WindowInsets.isImeVisible

    fun finish(refocusRow: Boolean) {
        if (!editing) return
        editing = false
        keyboardSeen = false
        keyboard?.hide()
        if (refocusRow) runCatching { row.requestFocus() }
    }

    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        withFrameNanos { }
        text = text.copy(selection = TextRange(text.text.length))
        runCatching { field.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(imeVisible, editing) {
        if (!editing) return@LaunchedEffect
        if (imeVisible) keyboardSeen = true else if (keyboardSeen) finish(refocusRow = true)
    }

    Box(
        Modifier
            .padding(horizontal = Metro.Dimens.MenuInset, vertical = 6.dp)
            .fillMaxWidth()
            .height(Metro.Dimens.MenuRowHeight)
            .then(
                rememberMetroInput(
                    onClick = { editing = true },
                    focusRequester = row,
                    frame = FrameStyle.Inside,
                    pressScale = false,
                ),
            )
            .background(if (editing) Metro.Colors.TextPrimary else Metro.Colors.RowFill)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (text.text.isEmpty()) {
            BasicText(
                text = placeholder,
                style = Metro.Type.MenuLabel.copy(
                    color = if (editing) Metro.Colors.Background.copy(alpha = 0.6f) else Metro.Colors.PivotInactive,
                ),
                maxLines = 1,
            )
        }
        BasicTextField(
            value = text,
            onValueChange = { v ->
                text = v
                onValueChange(v.text)
            },
            readOnly = !editing,
            singleLine = true,
            textStyle = Metro.Type.MenuLabel.copy(
                color = if (editing) Metro.Colors.Background else Metro.Colors.TextPrimary,
            ),
            cursorBrush = SolidColor(if (editing) Metro.Colors.Background else Metro.Colors.TextPrimary),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { finish(refocusRow = true) }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(field)
                .focusProperties { canFocus = editing }
                .onFocusChanged {
                    if (fieldFocused && !it.isFocused) finish(refocusRow = false)
                    fieldFocused = it.isFocused
                }
                .onPreviewKeyEvent { e ->
                    val native = e.nativeKeyEvent
                    when (native.keyCode) {
                        NativeKeyEvent.KEYCODE_ENTER, NativeKeyEvent.KEYCODE_NUMPAD_ENTER,
                        NativeKeyEvent.KEYCODE_ESCAPE, NativeKeyEvent.KEYCODE_BACK, NativeKeyEvent.KEYCODE_BUTTON_B,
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
}
