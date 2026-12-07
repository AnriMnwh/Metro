package app.metro.phone.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.metro.core.apps.ResolvedAppIcon
import app.metro.core.model.AppEntry
import app.metro.core.model.AppKey
import app.metro.core.model.AppShortcutItem
import app.metro.core.model.UiSound
import app.metro.core.ui.MetroEasings
import app.metro.core.ui.contentOnSurface
import app.metro.phone.LocalPhoneGraph
import app.metro.phone.data.AiLayoutArchitect
import app.metro.phone.data.LayoutDiffPreview
import app.metro.phone.data.UniversalSearchMath
import androidx.compose.ui.graphics.toArgb
import java.util.Calendar
import app.metro.phone.model.PhonePrefs
import app.metro.phone.model.ScreenPosture
import app.metro.phone.model.TileKind
import app.metro.phone.model.TileSpan
import app.metro.phone.ui.components.MetroGlyph
import app.metro.phone.ui.components.MetroGlyphIcon
import app.metro.phone.ui.motion.LocalTurnstile
import app.metro.phone.ui.motion.metroTilt
import app.metro.phone.ui.motion.turnstileFeatherItem
import app.metro.phone.ui.theme.AllAppsViewMode
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.PhoneDimens
import app.metro.phone.ui.theme.PhoneMotion
import app.metro.phone.ui.theme.PhoneType
import app.metro.phone.ui.theme.eraCase
import kotlinx.coroutines.launch

object AllAppsGrouping {
    val ALPHABET_KEYS: List<String> = listOf("#") + ('a'..'z').map { it.toString() }

    fun bucketFor(label: String): String {
        val ch = label.trimStart().firstOrNull()?.lowercaseChar() ?: return "#"
        return if (ch in 'a'..'z') ch.toString() else "#"
    }

    sealed interface RowItem {
        val id: String
        data class Header(val letter: String) : RowItem {
            override val id: String = "hdr_$letter"
        }
        data class SingleApp(val app: AppEntry) : RowItem {
            override val id: String = "app_${app.key.value}"
        }
        data class AppChunk(val letter: String, val chunkIndex: Int, val apps: List<AppEntry>) : RowItem {
            override val id: String = "chunk_${letter}_$chunkIndex"
        }
    }

    fun buildRows(
        apps: List<AppEntry>,
        query: String,
        hidden: Set<AppKey>,
        columnsPerRow: Int = 1,
    ): Pair<List<RowItem>, Map<String, Int>> {
        val q = query.trim()
        val visible = apps.filter { entry ->
            entry.key !in hidden && (q.isEmpty() || entry.label.contains(q, ignoreCase = true))
        }
        val rows = ArrayList<RowItem>(visible.size + 28)
        val letterToIndex = HashMap<String, Int>(28)

        if (q.isNotEmpty()) {
            if (columnsPerRow <= 1) {
                for (a in visible) rows += RowItem.SingleApp(a)
            } else {
                visible.chunked(columnsPerRow).forEachIndexed { idx, chunk ->
                    rows += RowItem.AppChunk("q", idx, chunk)
                }
            }
            return rows to letterToIndex
        }

        val grouped = linkedMapOf<String, MutableList<AppEntry>>()
        for (a in visible) {
            grouped.getOrPut(bucketFor(a.label)) { ArrayList() }.add(a)
        }
        for (letter in ALPHABET_KEYS) {
            val group = grouped[letter] ?: continue
            letterToIndex[letter] = rows.size
            rows += RowItem.Header(letter)
            if (columnsPerRow <= 1) {
                for (a in group) rows += RowItem.SingleApp(a)
            } else {
                group.chunked(columnsPerRow).forEachIndexed { idx, chunk ->
                    rows += RowItem.AppChunk(letter, idx, chunk)
                }
            }
        }
        return rows to letterToIndex
    }
}

private enum class AllAppsFilter { ALL, PINNED, WORK, HIDDEN }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AllAppsScreen(
    posture: ScreenPosture,
    prefs: PhonePrefs,
    isActivePage: Boolean,
    focusSearchNonce: Int = 0,
    dismissModalsNonce: Int = 0,
    onModalOpenChanged: (Boolean) -> Unit = {},
    onPinnedReturnToStart: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchToHandheld: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val context = LocalContext.current
    val scheme = LocalPhoneColors.current
    val turnstile = LocalTurnstile.current
    val scope = rememberCoroutineScope()

    val allApps by graph.catalog.apps.collectAsState()
    val contacts by graph.people.contacts.collectAsState()
    val startTiles by graph.layouts.tilesFor(posture).collectAsState()
    val hiddenApps by graph.layouts.hiddenApps.collectAsState()
    val lockedAppKeys by graph.lockedAppKeys.collectAsState()
    val lockedPackages by graph.lockedPackages.collectAsState()
    val hasAnyLockedTile by graph.hasAnyLockedTile.collectAsState()
    val aiState by graph.aiRuntime.state.collectAsState()
    val aiReady = prefs.aiFeaturesEnabled && aiState.isInferenceReady
    val aiBriefing by graph.aiBriefing.collectAsState()

    val pinnedKeys = remember(startTiles) {
        buildSet {
            for (t in startTiles) {
                when (val k = t.kind) {
                    is TileKind.App -> add(k.appKey)
                    is TileKind.LiveFolder -> k.children.forEach { add(it.appKey) }
                    else -> Unit
                }
            }
        }
    }
    val foldersOnStart = remember(startTiles) { startTiles.filter { it.kind is TileKind.LiveFolder } }
    val hasWorkApps = remember(allApps) { allApps.any { it.isWorkProfile } }

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AllAppsFilter.ALL) }
    var jumpGridOpen by remember { mutableStateOf(false) }
    var contextMenuApp by remember { mutableStateOf<AppEntry?>(null) }
    var lastMenuApp by remember { mutableStateOf<AppEntry?>(null) }
    var pairFirstApp by remember { mutableStateOf<AppEntry?>(null) }
    var batchMode by remember { mutableStateOf(false) }
    var batchSelected by remember { mutableStateOf(setOf<AppKey>()) }
    var batchSpan by remember { mutableStateOf(TileSpan.MEDIUM) }
    var contextShortcuts by remember { mutableStateOf<List<AppShortcutItem>>(emptyList()) }
    var aiCmdBusy by remember { mutableStateOf(false) }
    var aiCmdAnswer by remember { mutableStateOf<String?>(null) }
    var aiCmdPreview by remember { mutableStateOf<LayoutDiffPreview?>(null) }
    var aiCmdError by remember { mutableStateOf<String?>(null) }
    var aiCmdJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var aiCmdSeq by remember { mutableIntStateOf(0) }
    var consumedFocusNonce by remember { mutableIntStateOf(0) }
    val searchFocusRequester = remember { FocusRequester() }

    // Cancel any in-flight AI request and invalidate stale answers/previews on query, posture, tile, or page change
    LaunchedEffect(query, posture, startTiles, isActivePage) {
        aiCmdSeq++
        aiCmdJob?.cancel()
        aiCmdJob = null
        aiCmdBusy = false
        aiCmdAnswer = null
        aiCmdPreview = null
        aiCmdError = null
    }

    LaunchedEffect(dismissModalsNonce) {
        if (dismissModalsNonce > 0) {
            contextMenuApp = null
            jumpGridOpen = false
        }
    }
    LaunchedEffect(contextMenuApp != null || jumpGridOpen) {
        onModalOpenChanged(contextMenuApp != null || jumpGridOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onModalOpenChanged(false) }
    }

    val listState = rememberLazyListState()
    val isGridMode = prefs.allAppsViewMode == AllAppsViewMode.GRID
    val columnsPerRow = when {
        isGridMode -> if (posture == ScreenPosture.UNFOLDED_INNER) 5 else 3
        posture == ScreenPosture.UNFOLDED_INNER -> 3
        else -> 1
    }

    LaunchedEffect(isActivePage, prefs.autoFocusAllAppsSearch, focusSearchNonce) {
        if (isActivePage && (prefs.autoFocusAllAppsSearch || focusSearchNonce > consumedFocusNonce)) {
            consumedFocusNonce = focusSearchNonce
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    val mathResult = remember(query) { UniversalSearchMath.evaluate(query) }
    val quickCommand = remember(query, prefs.lightTheme, onSwitchToHandheld) {
        val q = query.trim().lowercase()
        when {
            q.length < 3 -> null
            q.contains("dark mode") || q.contains("dark theme") ->
                if (prefs.lightTheme) ("Switch to dark theme" to "dark") else null
            q.contains("light mode") || q.contains("light theme") ->
                if (!prefs.lightTheme) ("Switch to light theme" to "light") else null
            q == "settings" || q == "metro settings" || q == "launcher settings" ->
                ("Open Metro settings" to "settings")
            onSwitchToHandheld != null && (q.contains("handheld") || q.contains("console")) ->
                ("Switch to Handheld Dashboard" to "handheld")
            else -> null
        }
    }

    fun isLayoutCommandQuery(raw: String): Boolean {
        val q = raw.lowercase()
        return listOf("arrange", "layout", "move ", "resize ", "pin ", "unpin ", "group ", "folder", "backdrop")
            .any { q.contains(it) }
    }

    fun isBriefingCommandQuery(raw: String): Boolean {
        val q = raw.lowercase()
        return listOf("briefing", "summarize", "summary", "unread", "what did i miss", "catch me up")
            .any { q.contains(it) }
    }

    fun runUniversalAiCommand() {
        val q = query.trim()
        if (!aiReady || q.length < 3 || aiCmdBusy) return
        val reqSeq = ++aiCmdSeq
        val reqPosture = posture
        val reqTiles = startTiles
        aiCmdJob?.cancel()
        aiCmdBusy = true
        aiCmdError = null
        aiCmdAnswer = null
        aiCmdPreview = null
        aiCmdJob = scope.launch {
            try {
                when {
                    prefs.aiStartArchitect && isLayoutCommandQuery(q) -> {
                        val res = AiLayoutArchitect.proposeChanges(
                            runtime = graph.aiRuntime,
                            posture = reqPosture,
                            userRequest = q,
                            currentTiles = reqTiles,
                            installedApps = allApps,
                            lockedKeys = lockedAppKeys,
                            lockedPackages = lockedPackages,
                            hiddenApps = hiddenApps,
                            themeAccentArgb = scheme.accent.toArgb(),
                            allowLarge = prefs.allowLargeTiles,
                            includeAiTiles = aiReady && (prefs.aiDailyBriefing || prefs.aiNextUpTile),
                        )
                        if (reqSeq != aiCmdSeq || posture != reqPosture || startTiles != reqTiles) return@launch
                        res.onSuccess { preview -> aiCmdPreview = preview }
                            .onFailure { err -> aiCmdError = err.message ?: "Could not generate layout preview." }
                    }
                    prefs.aiDailyBriefing && isBriefingCommandQuery(q) -> {
                        val allPostureTiles = graph.layouts.coverTiles.value + graph.layouts.innerTiles.value
                        val briefingLocked = allPostureTiles.any { it.kind == TileKind.DailyBriefing && it.biometricLocked }
                        if (briefingLocked) {
                            if (reqSeq == aiCmdSeq) {
                                aiCmdError = "Daily Briefing tile is locked — unlock it from Start to read your digest."
                            }
                        } else {
                            val hour24 = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                            val fresh = graph.awaitRefreshAiBriefing(hour24, force = true)
                            if (reqSeq != aiCmdSeq) return@launch
                            if (fresh != null) {
                                aiCmdAnswer = "${fresh.headline}\n${fresh.detail}"
                            } else {
                                aiCmdError = "Could not generate an on-device briefing right now."
                            }
                        }
                    }
                    else -> {
                        val ans = graph.aiRuntime.generateText(
                            systemPrompt = "You are Metro's private on-device assistant. Reply concisely in 1 to 3 plain sentences with no markdown.",
                            userPrompt = q,
                        )
                        if (reqSeq != aiCmdSeq) return@launch
                        if (ans.isNullOrBlank()) {
                            aiCmdError = "On-device model did not return a response. Try a shorter query."
                        } else {
                            aiCmdAnswer = ans
                        }
                    }
                }
            } finally {
                if (reqSeq == aiCmdSeq) {
                    aiCmdBusy = false
                }
            }
        }
    }

    val matchingContacts = remember(contacts, query) {
        val q = query.trim()
        if (q.length < 2) emptyList() else contacts.filter {
            it.displayName.contains(q, ignoreCase = true) || it.phoneNumber.contains(q)
        }.take(4)
    }

    val filteredApps = remember(allApps, hiddenApps, pinnedKeys, filter) {
        when (filter) {
            AllAppsFilter.ALL -> allApps.filter { it.key !in hiddenApps }
            AllAppsFilter.PINNED -> allApps.filter { it.key in pinnedKeys && it.key !in hiddenApps }
            AllAppsFilter.WORK -> allApps.filter { it.isWorkProfile && it.key !in hiddenApps }
            AllAppsFilter.HIDDEN -> allApps.filter { it.key in hiddenApps }
        }
    }

    val (rows, letterToIndex) = remember(filteredApps, query, columnsPerRow) {
        AllAppsGrouping.buildRows(filteredApps, query, emptySet(), columnsPerRow)
    }

    // Intercept Back inside All Apps before letting the pager slide back to Start!
    val hasInnerState = isActivePage && (contextMenuApp != null || jumpGridOpen || pairFirstApp != null || batchMode || filter != AllAppsFilter.ALL || query.isNotEmpty())
    BackHandler(enabled = hasInnerState) {
        graph.sounds.play(UiSound.BACK)
        when {
            contextMenuApp != null -> contextMenuApp = null
            jumpGridOpen -> jumpGridOpen = false
            pairFirstApp != null -> pairFirstApp = null
            batchMode -> {
                batchMode = false
                batchSelected = emptySet()
            }
            filter != AllAppsFilter.ALL -> filter = AllAppsFilter.ALL
            query.isNotEmpty() -> query = ""
        }
    }

    LaunchedEffect(contextMenuApp) {
        val target = contextMenuApp
        if (target != null) lastMenuApp = target
        contextShortcuts = if (target != null && !target.isWorkProfile && !target.isPrivateSpace) {
            withContext(Dispatchers.IO) { graph.catalog.queryShortcuts(target.packageName, limit = 4) }
        } else {
            emptyList()
        }
    }

    fun isAppBiometricLocked(app: AppEntry): Boolean =
        app.key in lockedAppKeys || app.packageName in lockedPackages

    /** Enforces BiometricGate whenever a user tries to open or act on an app that is locked on Start! */
    fun guardLockedApp(app: AppEntry, actionTitle: String, block: () -> Unit) {
        if (isAppBiometricLocked(app)) {
            graph.biometrics.authenticate(context, actionTitle, onSuccess = block)
        } else {
            block()
        }
    }

    fun handleAppTap(app: AppEntry) {
        if (filter == AllAppsFilter.HIDDEN) {
            scope.launch {
                graph.layouts.setAppHidden(app.key, false)
                graph.sounds.play(UiSound.SELECT)
            }
            return
        }
        if (batchMode) {
            graph.sounds.play(UiSound.FOCUS)
            batchSelected = if (app.key in batchSelected) batchSelected - app.key else batchSelected + app.key
            return
        }
        val first = pairFirstApp
        if (first != null) {
            if (first.key == app.key) {
                pairFirstApp = null
                return
            }
            guardLockedApp(app, "Pair locked app") {
                val label = "${first.label.take(6)} + ${app.label.take(6)}"
                val lockPair = first.key in lockedAppKeys || app.key in lockedAppKeys
                scope.launch {
                    graph.layouts.pinTile(posture, TileKind.AppPair(first.key, app.key, label), TileSpan.MEDIUM)
                    if (lockPair) {
                        val newest = graph.layouts.tilesFor(posture).value.lastOrNull {
                            val k = it.kind as? TileKind.AppPair
                            k?.primaryKey == first.key && k.secondaryKey == app.key
                        }
                        if (newest != null && !newest.biometricLocked) {
                            graph.layouts.toggleBiometricLock(posture, newest.id)
                        }
                    }
                    pairFirstApp = null
                    graph.sounds.play(UiSound.SELECT)
                    onPinnedReturnToStart()
                }
            }
        } else {
            guardLockedApp(app, "Unlock ${app.label}") {
                graph.recordAppLaunch(app.key, isPrivateSpace = app.isPrivateSpace)
                graph.sounds.play(UiSound.LAUNCH)
                if (prefs.hapticTilt) graph.haptics.turnstileLaunch()
                turnstile.triggerLaunch(app.key.value, listState.firstVisibleItemIndex) {
                    graph.catalog.launch(app.key)
                }
            }
        }
    }

    val topBarClearance = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding().coerceAtLeast(16.dp)
    val bottomImeOrNav = WindowInsets.ime.union(WindowInsets.navigationBars)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val searchBar: @Composable () -> Unit = {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(PhoneDimens.SearchBoxHeight)
                    .border(PhoneDimens.SearchBorderWidth, scheme.searchBorder)
                    .background(scheme.canvas.copy(alpha = 0.85f))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            BasicText(
                                text = when {
                                    pairFirstApp != null -> "pick 2nd app for ${pairFirstApp!!.label}..."
                                    aiReady -> "Search apps, units, or ask AI".eraCase(prefs.headerEra)
                                    else -> "Search apps, math, units".eraCase(prefs.headerEra)
                                },
                                style = PhoneType.Body.copy(color = scheme.textMuted),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val firstApp = rows.firstNotNullOfOrNull { item ->
                                        when (item) {
                                            is AllAppsGrouping.RowItem.SingleApp -> item.app
                                            is AllAppsGrouping.RowItem.AppChunk -> item.apps.firstOrNull()
                                            else -> null
                                        }
                                    }
                                    if (firstApp != null) {
                                        handleAppTap(firstApp)
                                    } else if (query.isNotBlank()) {
                                        val encoded = Uri.encode(query.trim())
                                        graph.actions.start(Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$encoded".toUri()))
                                    }
                                },
                            ),
                            textStyle = PhoneType.Body.copy(color = scheme.textPrimary),
                            cursorBrush = SolidColor(scheme.accent),
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clickable { query = "" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MetroGlyphIcon(
                                glyph = MetroGlyph.CLOSE,
                                tint = scheme.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        MetroGlyphIcon(
                            glyph = MetroGlyph.SEARCH,
                            tint = scheme.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Box(
                Modifier
                    .size(PhoneDimens.SearchBoxHeight)
                    .border(PhoneDimens.SearchBorderWidth, scheme.searchBorder)
                    .clickable {
                        graph.sounds.play(UiSound.SELECT)
                        onOpenSettings()
                    },
                contentAlignment = Alignment.Center,
            ) {
                MetroGlyphIcon(MetroGlyph.SETTINGS, tint = scheme.textPrimary, modifier = Modifier.size(20.dp))
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(topBarClearance))

            if (pairFirstApp != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(scheme.accent)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        text = "App Pair: tap 2nd app to pair with ${pairFirstApp!!.label}",
                        style = PhoneType.Caption.copy(color = contentOnSurface(scheme.accent)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    BasicText(
                        text = "cancel",
                        style = PhoneType.BodyBold.copy(color = contentOnSurface(scheme.accent)),
                        modifier = Modifier.clickable { pairFirstApp = null }.padding(start = 10.dp),
                    )
                }
            }

            if (!prefs.bottomSearchBar) {
                searchBar()
            }

            // Filter + View + Batch Select Control Strip
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetroOutlineChip("all", selected = filter == AllAppsFilter.ALL, onClick = { filter = AllAppsFilter.ALL })
                MetroOutlineChip("pinned (${pinnedKeys.size})", selected = filter == AllAppsFilter.PINNED, onClick = { filter = AllAppsFilter.PINNED })
                if (hasWorkApps) {
                    MetroOutlineChip("work", selected = filter == AllAppsFilter.WORK, onClick = { filter = AllAppsFilter.WORK })
                }
                if (hiddenApps.isNotEmpty()) {
                    MetroOutlineChip("hidden (${hiddenApps.size})", selected = filter == AllAppsFilter.HIDDEN, onClick = { filter = AllAppsFilter.HIDDEN })
                }
                MetroOutlineChip(
                    text = if (isGridMode) "⊞ grid" else "☰ list",
                    selected = false,
                    onClick = {
                        graph.sounds.play(UiSound.SELECT)
                        val next = if (isGridMode) AllAppsViewMode.LIST else AllAppsViewMode.GRID
                        scope.launch { graph.settings.update { it.copy(allAppsViewMode = next) } }
                    },
                )
                MetroOutlineChip(
                    text = if (batchMode) "☑ selecting (${batchSelected.size})" else "☐ select",
                    selected = batchMode,
                    onClick = {
                        graph.sounds.play(UiSound.SELECT)
                        batchMode = !batchMode
                        if (!batchMode) batchSelected = emptySet()
                    },
                )
            }
            if (filter == AllAppsFilter.HIDDEN) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(scheme.surface)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText("Tap any hidden app to restore it.", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                    BasicText(
                        text = "restore all",
                        style = PhoneType.Caption.copy(color = scheme.accent),
                        modifier = Modifier.clickable {
                            scope.launch {
                                for (k in hiddenApps) graph.layouts.setAppHidden(k, false)
                                filter = AllAppsFilter.ALL
                            }
                        }.padding(4.dp),
                    )
                }
            }

            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 4.dp,
                    bottom = if (prefs.bottomSearchBar) 12.dp else navBottom + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                if (mathResult != null) {
                    item(key = "universal_math") {
                        var copied by remember(mathResult) { mutableStateOf(false) }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(scheme.accent)
                                .clickable {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText("Math Result", mathResult))
                                    graph.sounds.play(UiSound.SELECT)
                                    copied = true
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                BasicText(
                                    text = "= $mathResult",
                                    style = PhoneType.FolderTitle.copy(color = contentOnSurface(scheme.accent)),
                                )
                                BasicText(
                                    text = if (copied) "copied to clipboard" else "instant math & units · tap to copy",
                                    style = PhoneType.Caption.copy(color = contentOnSurface(scheme.accent).copy(alpha = 0.85f)),
                                )
                            }
                        }
                    }
                }

                if (quickCommand != null) {
                    item(key = "universal_quick_cmd") {
                        val (cmdLabel, cmdId) = quickCommand
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(scheme.surface)
                                .border(1.dp, scheme.accent)
                                .clickable {
                                    graph.sounds.play(UiSound.SELECT)
                                    when (cmdId) {
                                        "dark" -> scope.launch { graph.settings.update { it.copy(lightTheme = false) } }
                                        "light" -> scope.launch { graph.settings.update { it.copy(lightTheme = true) } }
                                        "settings" -> onOpenSettings()
                                        "handheld" -> onSwitchToHandheld?.invoke()
                                    }
                                    query = ""
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(cmdLabel, style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                            BasicText("run →", style = PhoneType.Caption.copy(color = scheme.accent))
                        }
                    }
                }

                if (aiReady && query.trim().length >= 3) {
                    item(key = "universal_ai_command") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(scheme.surface)
                                .border(1.dp, scheme.accent.copy(alpha = 0.85f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !aiCmdBusy) {
                                        graph.sounds.play(UiSound.SELECT)
                                        runUniversalAiCommand()
                                    },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    BasicText(
                                        text = if (aiCmdBusy) "Thinking..." else "Ask AI: \"${query.trim().take(36)}\"",
                                        style = PhoneType.BodyBold.copy(color = scheme.textPrimary),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    BasicText(
                                        text = when {
                                            prefs.aiStartArchitect && isLayoutCommandQuery(query) -> "Preview layout change"
                                            prefs.aiDailyBriefing && isBriefingCommandQuery(query) -> "Daily Briefing summary"
                                            else -> aiState.tierLabel
                                        },
                                        style = PhoneType.Caption.copy(color = scheme.accent),
                                    )
                                }
                                BasicText(
                                    text = if (aiCmdBusy) "..." else "run →",
                                    style = PhoneType.Caption.copy(color = scheme.accent),
                                )
                            }

                            aiCmdError?.let { err ->
                                BasicText(err, style = PhoneType.Caption.copy(color = scheme.textSecondary))
                            }

                            aiCmdAnswer?.let { ans ->
                                Column(
                                    Modifier.fillMaxWidth().background(scheme.surfaceSubtle).padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    BasicText(ans, style = PhoneType.Body.copy(color = scheme.textPrimary))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        MetroOutlineChip("copy", false, {
                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("Metro AI", ans))
                                            graph.sounds.play(UiSound.SELECT)
                                        })
                                        MetroOutlineChip("clear", false, { aiCmdAnswer = null })
                                    }
                                }
                            }

                            val preview = aiCmdPreview
                            if (preview != null) {
                                Column(
                                    Modifier.fillMaxWidth().background(scheme.surfaceSubtle).padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    BasicText(preview.summary, style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                                    for (line in preview.diffLines.take(6)) {
                                        BasicText("• $line", style = PhoneType.Caption.copy(color = scheme.textSecondary))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        MetroOutlineChip("apply", true, {
                                            if (preview.posture != posture) {
                                                aiCmdPreview = null
                                                return@MetroOutlineChip
                                            }
                                            val doApply = {
                                                scope.launch {
                                                    graph.layouts.applyArchitectLayout(preview.posture, preview.resultingTiles) { wid ->
                                                        graph.widgets.deleteId(wid)
                                                    }
                                                    graph.sounds.play(UiSound.SELECT)
                                                    aiCmdPreview = null
                                                    query = ""
                                                    onPinnedReturnToStart()
                                                }
                                                Unit
                                            }
                                            if (preview.touchesLockedTiles || hasAnyLockedTile) {
                                                graph.biometrics.authenticate(context, "Apply AI layout changes", onSuccess = { doApply() })
                                            } else {
                                                doApply()
                                            }
                                        })
                                        MetroOutlineChip("cancel", false, { aiCmdPreview = null })
                                    }
                                }
                            }
                        }
                    }
                }

                if (matchingContacts.isNotEmpty()) {
                    item(key = "universal_contacts_hdr") {
                        BasicText(
                            text = "PEOPLE",
                            style = PhoneType.SectionLabel.copy(color = scheme.accent),
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                        )
                    }
                    itemsIndexed(matchingContacts, key = { _, c -> "contact_${c.id}" }) { _, c ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(scheme.surface)
                                .clickable {
                                    graph.sounds.play(UiSound.LAUNCH)
                                    if (c.phoneNumber.isNotEmpty()) {
                                        graph.actions.start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.phoneNumber, null)))
                                    } else {
                                        val uri = android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, c.id)
                                        graph.actions.start(Intent(Intent.ACTION_VIEW, uri))
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                BasicText(c.displayName, style = PhoneType.BodyBold.copy(color = scheme.textPrimary))
                                BasicText(
                                    text = c.phoneNumber.ifEmpty { "open contact card" },
                                    style = PhoneType.Caption.copy(color = scheme.textMuted),
                                )
                            }
                            BasicText(
                                text = if (c.phoneNumber.isNotEmpty()) "call →" else "view →",
                                style = PhoneType.Caption.copy(color = scheme.accent),
                            )
                        }
                    }
                }

                itemsIndexed(rows, key = { _, item -> item.id }) { idx, row ->
                    when (row) {
                        is AllAppsGrouping.RowItem.Header -> {
                            Box(
                                Modifier
                                    .padding(top = if (idx == 0) 2.dp else 10.dp, bottom = 2.dp)
                                    .size(PhoneDimens.JumpSquareSize)
                                    .border(PhoneDimens.JumpBorderWidth, scheme.accent)
                                    .clickable {
                                        graph.sounds.play(UiSound.FLYOUT_OPEN)
                                        jumpGridOpen = true
                                    }
                                    .padding(start = 7.dp, bottom = 4.dp),
                                contentAlignment = Alignment.BottomStart,
                            ) {
                                BasicText(
                                    text = row.letter,
                                    style = PhoneType.JumpHeader.copy(color = scheme.accent),
                                )
                            }
                        }

                        is AllAppsGrouping.RowItem.SingleApp -> {
                            AllAppsEntryRow(
                                app = row.app,
                                isLocked = isAppBiometricLocked(row.app),
                                isPinned = row.app.key in pinnedKeys,
                                batchMode = batchMode,
                                isBatchSelected = row.app.key in batchSelected,
                                prefs = prefs,
                                onTap = { handleAppTap(row.app) },
                                onLongPress = {
                                    graph.sounds.play(UiSound.FLYOUT_OPEN)
                                    contextMenuApp = row.app
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .turnstileFeatherItem(
                                        itemId = row.app.key.value,
                                        gridRow = idx,
                                        gridCol = 0,
                                        style = prefs.launchTransition,
                                    ),
                            )
                        }

                        is AllAppsGrouping.RowItem.AppChunk -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(if (isGridMode) 8.dp else 12.dp),
                            ) {
                                row.apps.forEachIndexed { colIdx, app ->
                                    if (isGridMode) {
                                        AllAppsGridCell(
                                            app = app,
                                            isLocked = isAppBiometricLocked(app),
                                            isPinned = app.key in pinnedKeys,
                                            batchMode = batchMode,
                                            isBatchSelected = app.key in batchSelected,
                                            prefs = prefs,
                                            onTap = { handleAppTap(app) },
                                            onLongPress = {
                                                graph.sounds.play(UiSound.FLYOUT_OPEN)
                                                contextMenuApp = app
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .turnstileFeatherItem(
                                                    itemId = app.key.value,
                                                    gridRow = idx,
                                                    gridCol = colIdx,
                                                    style = prefs.launchTransition,
                                                ),
                                        )
                                    } else {
                                        AllAppsEntryRow(
                                            app = app,
                                            isLocked = isAppBiometricLocked(app),
                                            isPinned = app.key in pinnedKeys,
                                            batchMode = batchMode,
                                            isBatchSelected = app.key in batchSelected,
                                            prefs = prefs,
                                            onTap = { handleAppTap(app) },
                                            onLongPress = {
                                                graph.sounds.play(UiSound.FLYOUT_OPEN)
                                                contextMenuApp = app
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .turnstileFeatherItem(
                                                    itemId = app.key.value,
                                                    gridRow = idx,
                                                    gridCol = colIdx,
                                                    style = prefs.launchTransition,
                                                ),
                                        )
                                    }
                                }
                                repeat(columnsPerRow - row.apps.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                if (query.trim().isNotEmpty()) {
                    item(key = "universal_web_search") {
                        val qTrim = query.trim()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .background(scheme.surface)
                                .border(1.dp, scheme.accent)
                                .clickable {
                                    graph.sounds.play(UiSound.LAUNCH)
                                    val encoded = Uri.encode(qTrim)
                                    graph.actions.start(Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$encoded".toUri()))
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(
                                text = "search web for \"$qTrim\"",
                                style = PhoneType.Body.copy(color = scheme.textPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            BasicText("→", style = PhoneType.BodyBold.copy(color = scheme.accent))
                        }
                    }
                }

                if (hiddenApps.isNotEmpty() && query.isEmpty()) {
                    item(key = "hidden_footer") {
                        BasicText(
                            text = "${hiddenApps.size} hidden app${if (hiddenApps.size == 1) "" else "s"} — tap to restore all",
                            style = PhoneType.Caption.copy(color = scheme.textMuted),
                            modifier = Modifier
                                .padding(top = 14.dp, bottom = 8.dp)
                                .clickable {
                                    scope.launch {
                                        for (k in hiddenApps) graph.layouts.setAppHidden(k, false)
                                    }
                                },
                        )
                    }
                }
            }

            // Batch Multi-Select Action Bar
            if (batchMode) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(scheme.surface)
                        .border(1.dp, scheme.accent)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText("size:", style = PhoneType.Caption.copy(color = scheme.textMuted))
                        for (sp in listOf(TileSpan.SMALL, TileSpan.MEDIUM, TileSpan.WIDE)) {
                            MetroOutlineChip(sp.code, selected = batchSpan == sp, onClick = { batchSpan = sp })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetroOutlineChip(
                            text = "+ pin ${batchSelected.size} to start",
                            selected = batchSelected.isNotEmpty(),
                            onClick = {
                                if (batchSelected.isEmpty()) return@MetroOutlineChip
                                val keys = batchSelected.toList()
                                val hasLocked = keys.any { it in lockedAppKeys }
                                val doPin = {
                                    scope.launch {
                                        graph.layouts.pinMultipleApps(posture, keys, batchSpan)
                                        graph.sounds.play(UiSound.SELECT)
                                        batchMode = false
                                        batchSelected = emptySet()
                                        if (!prefs.stayInAllAppsOnPin) onPinnedReturnToStart()
                                    }
                                }
                                if (hasLocked) graph.biometrics.authenticate(context, "Pin locked apps", onSuccess = { doPin() }) else doPin()
                            },
                        )
                        MetroOutlineChip(
                            text = "+ new folder (${batchSelected.size})",
                            selected = false,
                            onClick = {
                                if (batchSelected.isEmpty()) return@MetroOutlineChip
                                val keys = batchSelected.toList()
                                val hasLocked = keys.any { it in lockedAppKeys }
                                val doCreate = {
                                    scope.launch {
                                        val fid = graph.layouts.createFolderWithApps(posture, "folder", keys)
                                        if (hasLocked) graph.layouts.toggleBiometricLock(posture, fid)
                                        graph.sounds.play(UiSound.SELECT)
                                        batchMode = false
                                        batchSelected = emptySet()
                                        if (!prefs.stayInAllAppsOnPin) onPinnedReturnToStart()
                                    }
                                }
                                if (hasLocked) graph.biometrics.authenticate(context, "Create folder with locked apps", onSuccess = { doCreate() }) else doCreate()
                            },
                        )
                        MetroOutlineChip(
                            text = "hide ${batchSelected.size}",
                            selected = false,
                            onClick = {
                                if (batchSelected.isEmpty()) return@MetroOutlineChip
                                val keys = batchSelected.toList()
                                val hasLocked = keys.any { it in lockedAppKeys }
                                val doHide = {
                                    scope.launch {
                                        for (k in keys) graph.layouts.setAppHidden(k, true)
                                        batchMode = false
                                        batchSelected = emptySet()
                                    }
                                }
                                if (hasLocked) graph.biometrics.authenticate(context, "Hide locked apps", onSuccess = { doHide() }) else doHide()
                            },
                        )
                        MetroOutlineChip("cancel", selected = false, onClick = {
                            batchMode = false
                            batchSelected = emptySet()
                        })
                    }
                }
            }

            if (prefs.bottomSearchBar) {
                Box(
                    Modifier
                        .background(scheme.canvas.copy(alpha = 0.94f))
                        .windowInsetsPadding(bottomImeOrNav),
                ) {
                    searchBar()
                }
            }
        }

        // Authentic 3D SwivelTransition Semantic Zoom Alphabet Jump Grid (responsive 4-col portrait / 7-col wide + scrollable!)
        AnimatedVisibility(
            visible = jumpGridOpen,
            enter = fadeIn(tween(110)),
            exit = fadeOut(tween(110)),
            modifier = Modifier.fillMaxSize(),
        ) {
            AlphabetSwivelJumpGrid(
                availableLetters = letterToIndex.keys,
                onSelectLetter = { letter ->
                    graph.sounds.play(UiSound.SELECT)
                    jumpGridOpen = false
                    letterToIndex[letter]?.let { targetIdx ->
                        scope.launch { listState.scrollToItem(targetIdx) }
                    }
                },
                onDismiss = {
                    graph.sounds.play(UiSound.BACK)
                    jumpGridOpen = false
                },
            )
        }

        // Classic WP 8.1 Inline App Context Menu Overlay (preserves exit fade, blocks card click-through, scrollable)
        AnimatedVisibility(
            visible = contextMenuApp != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(100)),
            modifier = Modifier.fillMaxSize(),
        ) {
            val menuTarget = contextMenuApp ?: lastMenuApp
            if (menuTarget != null) {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(scheme.scrim)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { contextMenuApp = null },
                            )
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Final)
                                        ev.changes.forEach { if (!it.isConsumed) it.consume() }
                                    }
                                }
                            },
                    )
                    Column(
                        Modifier
                            .fillMaxWidth(0.86f)
                            .heightIn(max = 520.dp)
                            .verticalScroll(rememberScrollState())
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
                            text = menuTarget.label.eraCase(prefs.headerEra),
                            style = PhoneType.FolderTitle.copy(color = scheme.textPrimary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // Direct Pin with Size Selection (1x1, 2x2, 4x2) + Pin & Stay!
                        BasicText("PIN TO START AS", style = PhoneType.Caption.copy(color = scheme.accent))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (sp in listOf(TileSpan.SMALL, TileSpan.MEDIUM, TileSpan.WIDE)) {
                                MetroOutlineChip("${sp.code} ${sp.displayName}", selected = sp == TileSpan.MEDIUM, onClick = {
                                    contextMenuApp = null
                                    guardLockedApp(menuTarget, "Pin locked app") {
                                        scope.launch {
                                            graph.layouts.pinTile(posture, TileKind.App(menuTarget.key), sp)
                                            graph.sounds.play(UiSound.SELECT)
                                            if (!prefs.stayInAllAppsOnPin) onPinnedReturnToStart()
                                        }
                                    }
                                })
                            }
                            MetroOutlineChip("pin & stay", selected = false, onClick = {
                                contextMenuApp = null
                                guardLockedApp(menuTarget, "Pin locked app") {
                                    scope.launch {
                                        graph.layouts.pinTile(posture, TileKind.App(menuTarget.key), TileSpan.MEDIUM)
                                        graph.sounds.play(UiSound.SELECT)
                                    }
                                }
                            })
                        }
                        if (foldersOnStart.isNotEmpty()) {
                            BasicText("ADD TO FOLDER", style = PhoneType.Caption.copy(color = scheme.accent))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (fTile in foldersOnStart) {
                                    val fname = (fTile.kind as? TileKind.LiveFolder)?.name ?: "folder"
                                    MetroOutlineChip("↳ $fname", selected = false, onClick = {
                                        contextMenuApp = null
                                        guardLockedApp(menuTarget, "Add locked app to folder") {
                                            val doAdd = {
                                                scope.launch {
                                                    graph.layouts.addAppsToFolder(posture, fTile.id, listOf(menuTarget.key))
                                                    if (menuTarget.key in lockedAppKeys && !fTile.biometricLocked) {
                                                        graph.layouts.toggleBiometricLock(posture, fTile.id)
                                                    }
                                                    graph.sounds.play(UiSound.SELECT)
                                                }
                                            }
                                            if (fTile.biometricLocked) {
                                                graph.biometrics.authenticate(context, "Modify locked folder", onSuccess = { doAdd() })
                                            } else {
                                                doAdd()
                                            }
                                        }
                                    })
                                }
                            }
                        }
                        ContextMenuItem("select multiple apps") {
                            contextMenuApp = null
                            batchMode = true
                            batchSelected = setOf(menuTarget.key)
                        }
                        ContextMenuItem("create app pair") {
                            contextMenuApp = null
                            guardLockedApp(menuTarget, "Pair locked app") {
                                pairFirstApp = menuTarget
                                graph.sounds.play(UiSound.SELECT)
                            }
                        }
                        if (posture == ScreenPosture.UNFOLDED_INNER) {
                            ContextMenuItem("open side-by-side") {
                                contextMenuApp = null
                                guardLockedApp(menuTarget, "Unlock ${menuTarget.label}") {
                                    graph.sounds.play(UiSound.LAUNCH)
                                    graph.catalog.launchAdjacent(menuTarget.key)
                                }
                            }
                        }
                        for (sc in contextShortcuts) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicText(
                                    text = "↳ ${sc.label.lowercase()}",
                                    style = PhoneType.AppListRow.copy(color = scheme.textPrimary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            contextMenuApp = null
                                            guardLockedApp(menuTarget, "Unlock ${menuTarget.label}") {
                                                graph.sounds.play(UiSound.LAUNCH)
                                                graph.catalog.launchShortcut(sc)
                                            }
                                        }
                                        .padding(vertical = 4.dp),
                                )
                                MetroOutlineChip("+ pin", selected = false, onClick = {
                                    contextMenuApp = null
                                    guardLockedApp(menuTarget, "Pin locked shortcut") {
                                        scope.launch {
                                            graph.layouts.pinTile(posture, TileKind.AppShortcut(sc.packageName, sc.shortcutId, sc.label), TileSpan.MEDIUM)
                                            graph.sounds.play(UiSound.SELECT)
                                            if (!prefs.stayInAllAppsOnPin) onPinnedReturnToStart()
                                        }
                                    }
                                })
                            }
                        }
                        ContextMenuItem("app info") {
                            contextMenuApp = null
                            guardLockedApp(menuTarget, "Inspect locked app") {
                                graph.catalog.openAppInfo(menuTarget.key)
                            }
                        }
                        ContextMenuItem("hide from all apps") {
                            contextMenuApp = null
                            guardLockedApp(menuTarget, "Hide locked app") {
                                scope.launch { graph.layouts.setAppHidden(menuTarget.key, true) }
                            }
                        }
                        if (!menuTarget.isSystem) {
                            ContextMenuItem("uninstall", accent = Color(0xFFE51400)) {
                                contextMenuApp = null
                                guardLockedApp(menuTarget, "Uninstall locked app") {
                                    graph.catalog.requestUninstall(menuTarget.key)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuItem(label: String, accent: Color? = null, onClick: () -> Unit) {
    val scheme = LocalPhoneColors.current
    BasicText(
        text = label,
        style = PhoneType.AppListRow.copy(color = accent ?: scheme.textPrimary),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AllAppsEntryRow(
    app: AppEntry,
    isLocked: Boolean,
    isPinned: Boolean,
    batchMode: Boolean,
    isBatchSelected: Boolean,
    prefs: PhonePrefs,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    var icon by remember(app.key, prefs.iconPackPackage) { mutableStateOf(graph.icons.peek(app.key, 96)) }
    LaunchedEffect(app.key, prefs.iconPackPackage) { if (icon == null) icon = graph.icons.load(app.key, 96) }

    Row(
        modifier = modifier
            .background(if (isBatchSelected) scheme.accent.copy(alpha = 0.22f) else Color.Transparent)
            .metroTilt(colSpan = 4, rowSpan = 1, hapticOnPress = prefs.hapticTilt)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(vertical = 4.dp, horizontal = if (isBatchSelected) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (batchMode) {
            Box(
                Modifier
                    .size(22.dp)
                    .border(2.dp, if (isBatchSelected) scheme.accent else scheme.textSecondary)
                    .background(if (isBatchSelected) scheme.accent else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                if (isBatchSelected) {
                    BasicText("✓", style = PhoneType.Caption.copy(color = contentOnSurface(scheme.accent)))
                }
            }
        }
        Box(
            Modifier
                .size(PhoneDimens.AllAppsIconBox)
                .background(scheme.accent),
            contentAlignment = Alignment.Center,
        ) {
            val mono = icon?.monochromeGlyph
            if (mono != null) {
                Image(
                    bitmap = mono,
                    contentDescription = app.label,
                    colorFilter = ColorFilter.tint(contentOnSurface(scheme.accent)),
                    modifier = Modifier.size(26.dp),
                )
            } else if (icon != null) {
                Image(
                    bitmap = icon!!.fullIcon,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (app.isWorkProfile) {
                BasicText(
                    text = "💼",
                    style = PhoneType.Caption.copy(color = Color.White),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(1.dp),
                )
            }
        }
        BasicText(
            text = if (isLocked) "${app.label} 🔒" else app.label,
            style = PhoneType.AppListRow.copy(color = scheme.textPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isPinned && !batchMode) {
            BasicText("pinned", style = PhoneType.Caption.copy(color = scheme.accent))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AllAppsGridCell(
    app: AppEntry,
    isLocked: Boolean,
    isPinned: Boolean,
    batchMode: Boolean,
    isBatchSelected: Boolean,
    prefs: PhonePrefs,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val graph = LocalPhoneGraph.current
    val scheme = LocalPhoneColors.current
    var icon by remember(app.key, prefs.iconPackPackage) { mutableStateOf(graph.icons.peek(app.key, 96)) }
    LaunchedEffect(app.key, prefs.iconPackPackage) { if (icon == null) icon = graph.icons.load(app.key, 96) }

    Column(
        modifier = modifier
            .background(if (isBatchSelected) scheme.accent.copy(alpha = 0.24f) else scheme.surface)
            .then(if (isBatchSelected) Modifier.border(2.dp, scheme.accent) else Modifier)
            .metroTilt(colSpan = 2, rowSpan = 2, hapticOnPress = prefs.hapticTilt)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(48.dp)
                .background(scheme.accent),
            contentAlignment = Alignment.Center,
        ) {
            val mono = icon?.monochromeGlyph
            if (mono != null) {
                Image(
                    bitmap = mono,
                    contentDescription = app.label,
                    colorFilter = ColorFilter.tint(contentOnSurface(scheme.accent)),
                    modifier = Modifier.size(30.dp),
                )
            } else if (icon != null) {
                Image(
                    bitmap = icon!!.fullIcon,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isPinned && !batchMode) {
                BasicText(
                    text = "•",
                    style = PhoneType.BodyBold.copy(color = contentOnSurface(scheme.accent)),
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 3.dp),
                )
            }
            if (isBatchSelected) {
                BasicText(
                    text = "✓",
                    style = PhoneType.Caption.copy(color = contentOnSurface(scheme.accent)),
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 3.dp),
                )
            }
        }
        BasicText(
            text = if (isLocked) "${app.label} 🔒" else app.label,
            style = PhoneType.Caption.copy(color = scheme.textPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AlphabetSwivelJumpGrid(
    availableLetters: Set<String>,
    onSelectLetter: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    val swivelAnim = remember { Animatable(90f) }
    LaunchedEffect(Unit) {
        swivelAnim.animateTo(0f, tween(PhoneMotion.SwivelHalfMs * 2, easing = MetroEasings.TurnstileIn))
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(scheme.canvas.copy(alpha = 0.96f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Final)
                            ev.changes.forEach { if (!it.isConsumed) it.consume() }
                        }
                    }
                },
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
        val cols = if (maxWidth > maxHeight) 7 else 4
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            AllAppsGrouping.ALPHABET_KEYS.chunked(cols).forEachIndexed { rowIdx, rowLetters ->
                val rowAngle = (swivelAnim.value - rowIdx * 6f).coerceIn(0f, 90f)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            rotationX = rowAngle
                            cameraDistance = 14f * density
                            alpha = 1f - (rowAngle / 110f)
                        },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (letter in rowLetters) {
                        val active = letter in availableLetters
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .background(if (active) scheme.accent else scheme.surfaceSubtle)
                                .then(
                                    if (active) Modifier.clickable { onSelectLetter(letter) } else Modifier,
                                )
                                .padding(start = 10.dp, bottom = 6.dp),
                            contentAlignment = Alignment.BottomStart,
                        ) {
                            BasicText(
                                text = letter,
                                style = PhoneType.JumpGridCell.copy(
                                    color = if (active) contentOnSurface(scheme.accent) else scheme.textMuted,
                                ),
                            )
                        }
                    }
                    repeat(cols - rowLetters.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        }
    }
}
