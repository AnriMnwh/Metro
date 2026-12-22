package app.metro.launcher.ui.switcher

import android.content.Intent
import android.view.KeyEvent as NativeKeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.Feature
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.Overlay
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.RecentAppRecord
import app.metro.launcher.core.RunningRom
import app.metro.launcher.core.SnapSupport
import app.metro.launcher.core.SwitcherCard
import app.metro.launcher.core.TileArt
import app.metro.launcher.core.UiSound
import app.metro.launcher.core.buildSwitcherCards
import app.metro.launcher.core.isOn
import app.metro.launcher.core.switcherPlaytime
import app.metro.launcher.core.switcherRelativeTime
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.HeroCaption
import app.metro.launcher.ui.components.MenuRowLayout
import app.metro.launcher.ui.components.MenuTitleBlock
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.MetroLayer
import app.metro.launcher.ui.components.OledSeparator
import app.metro.launcher.ui.components.PackageIcon
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.artPlaceholder
import app.metro.launcher.ui.components.contentOnAccent
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.guide.findActivity
import app.metro.launcher.ui.guide.rememberResumeTick
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalOled
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.ui.theme.marginEnd
import app.metro.launcher.ui.theme.marginStart
import app.metro.launcher.unified.LocalUnifiedBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Callbacks for [HeroDeckSwitcher], supplied either by [AppSwitcherOverlay] (in-launcher) or
 * [app.metro.launcher.guide.GuideOverlay] (in-game Accessibility overlay).
 *
 * [onCloseApp] must run on a scope that outlives the overlay's composition so dismissing the overlay mid-close never
 * cancels force-stop.
 */
class SwitcherActions(
    val onSwitch: (SwitcherCard) -> Unit,
    val onSnap: ((SwitcherCard) -> Unit)? = null,
    val onCloseApp: ((SwitcherCard) -> Unit)? = null,
    val onHome: (() -> Unit)? = null,
    val onQuickSettings: () -> Unit,
    val onAllowUsageAccess: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * In-launcher Hero Deck App switcher overlay ([Overlay.AppSwitcher]), hosted by [app.metro.launcher.ui.MetroRoot].
 */
@Composable
fun AppSwitcherOverlay(visible: Boolean = true, onEvent: (NavEvent) -> Unit) {
    val graph = LocalAppGraph.current
    val bridge = LocalUnifiedBridge.current
    val context = LocalContext.current
    val fallbackScope = rememberCoroutineScope()
    val hostScope = (context.findActivity() as? LifecycleOwner)?.lifecycleScope ?: fallbackScope
    val emit by rememberUpdatedState(onEvent)
    val resume = rememberResumeTick()

    val prefs by graph.settings.prefs.collectAsStateWithLifecycle(LauncherPrefs())
    val apps by graph.apps.apps.collectAsStateWithLifecycle()
    val recents by graph.library.recents.collectAsStateWithLifecycle(emptyList())
    val hidden by graph.library.hidden.collectAsStateWithLifecycle(emptySet())
    val hasUsageAccess = remember(resume) { graph.usage.hasAccess }
    val snapEnabled = prefs.isOn(Feature.SNAP) && graph.snap.support != SnapSupport.NONE

    val pg = bridge?.phoneGraph
    val locksReady = pg == null || pg.layouts.loaded.collectAsState().value
    val lockedKeys = pg?.lockedAppKeys?.collectAsState()?.value ?: emptySet()
    val lockedPackages = pg?.lockedPackages?.collectAsState()?.value ?: emptySet()

    var removedIds by remember { mutableStateOf(emptySet<String>()) }
    var removedPackages by remember { mutableStateOf(emptySet<String>()) }
    var canCloseApps by remember { mutableStateOf(false) }
    var usageRecents by remember { mutableStateOf<List<RecentAppRecord>>(emptyList()) }
    var runningRoms by remember { mutableStateOf<Map<String, RunningRom>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }

    // Fresh open clears transient removals so apps revisited later are not stuck hidden.
    LaunchedEffect(visible) {
        if (visible) {
            removedIds = emptySet()
            removedPackages = emptySet()
        }
    }

    LaunchedEffect(visible, hasUsageAccess, resume) {
        if (!visible) return@LaunchedEffect
        loading = true
        launch { canCloseApps = graph.guide.canCloseApps() }
        withTimeoutOrNull(1_500L) { graph.apps.settled.first { it } }
        val recentList = if (hasUsageAccess) {
            // Request extra headroom so hidden/removed apps do not shrink the visible deck below 12.
            graph.usage.recentForegroundApps(excludingPackage = context.packageName, limit = 24)
        } else {
            emptyList()
        }
        val romsMap = LinkedHashMap<String, RunningRom>()
        for (rec in recentList) {
            graph.roms.running(rec.packageName)?.let { romsMap[rec.packageName] = it }
        }
        usageRecents = recentList
        runningRoms = romsMap
        loading = false
    }

    val cards = remember(
        locksReady, apps, usageRecents, recents, runningRoms, hidden, removedIds, removedPackages,
        lockedKeys, lockedPackages, context.packageName,
    ) {
        if (!locksReady) {
            emptyList()
        } else {
            buildSwitcherCards(
                apps = apps,
                usageRecents = usageRecents,
                libraryRecents = recents,
                activeSession = null,
                runningRoms = runningRoms,
                hidden = hidden,
                excludedPackages = setOf(context.packageName),
                removedIds = removedIds,
                removedPackages = removedPackages,
                lockedKeys = lockedKeys,
                lockedPackages = lockedPackages,
                hideLockedNonActive = false,
            )
        }
    }
    val cardsNow by rememberUpdatedState(cards)
    val locksReadyNow by rememberUpdatedState(locksReady)

    fun isCardLocked(card: SwitcherCard): Boolean {
        val phone = pg ?: return false
        return (card.entry?.key != null && card.entry.key in phone.lockedAppKeys.value) ||
            (card.packageName.isNotEmpty() && card.packageName in phone.lockedPackages.value)
    }

    fun runProtected(vararg targets: SwitcherCard, action: () -> Unit) {
        if (!locksReadyNow) return
        val lockedTarget = targets.firstOrNull(::isCardLocked)
        val phone = pg
        val act = context.findActivity()
        if (lockedTarget != null && phone != null) {
            if (act != null) {
                phone.biometrics.authenticate(act, "Unlock ${lockedTarget.label}", onSuccess = action)
            } else {
                Toast.makeText(context, "Unlock ${lockedTarget.label} first", Toast.LENGTH_SHORT).show()
            }
        } else {
            action()
        }
    }

    val close = { emit(NavEvent.CloseOverlay) }

    val actions = remember(graph, context, pg, hostScope) {
        SwitcherActions(
            onSwitch = { card ->
                runProtected(card) {
                    close()
                    val entry = card.entry
                    if (entry != null) {
                        if (graph.apps.launch(entry.key)) return@runProtected
                        if (entry.rom != null) {
                            Toast.makeText(context, "Couldn't open ${card.label}", Toast.LENGTH_SHORT).show()
                            return@runProtected
                        }
                    }
                    val pkg = card.packageName.takeIf { it.isNotBlank() } ?: return@runProtected
                    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                    val started = intent != null && runCatching {
                        context.startActivity(
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                        )
                        true
                    }.getOrDefault(false)
                    if (!started) {
                        Toast.makeText(context, "Couldn't open ${card.label}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onSnap = { card ->
                if (card.entry?.rom != null) {
                    Toast.makeText(context, "${card.label} can't open side by side", Toast.LENGTH_SHORT).show()
                    return@SwitcherActions
                }
                val all = graph.apps.apps.value
                val sideKey = card.entry?.key
                    ?: all.firstOrNull { it.rom == null && it.packageName == card.packageName }?.key
                // Resolve a concrete mainKey from another non-matching card; never pass mainKey = null.
                val resolvedMain = cardsNow.firstNotNullOfOrNull { other ->
                    if (other.packageName == card.packageName || other.packageName.isBlank()) return@firstNotNullOfOrNull null
                    val key = other.entry?.key
                        ?: all.firstOrNull { it.rom == null && it.packageName == other.packageName }?.key
                    key?.let { other to it }
                }
                if (sideKey == null || resolvedMain == null) {
                    Toast.makeText(context, "${card.label} can't open side by side", Toast.LENGTH_SHORT).show()
                } else {
                    val (mainCard, mainKey) = resolvedMain
                    runProtected(card, mainCard) {
                        hostScope.launch {
                            if (graph.snap.snap(sideKey, mainKey)) {
                                close()
                            } else {
                                Toast.makeText(context, "Couldn't open ${card.label} side by side", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            onCloseApp = { card ->
                if (!card.canClose || card.packageName.isBlank()) return@SwitcherActions
                runProtected(card) {
                    val pkg = card.packageName
                    hostScope.launch {
                        val closed = withContext(NonCancellable) { graph.guide.closeApp(pkg) }
                        if (closed) {
                            graph.roms.markEnded(pkg)
                            removedIds = removedIds + card.id
                            removedPackages = removedPackages + pkg
                            runningRoms = runningRoms - pkg
                        } else {
                            Toast.makeText(context, "Couldn't close ${card.label}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onHome = null,
            onQuickSettings = {
                emit(NavEvent.CloseOverlay)
                emit(NavEvent.Open(Overlay.Guide))
            },
            onAllowUsageAccess = {
                close()
                graph.usage.openAccessSettings()
            },
            onDismiss = close,
        )
    }

    HeroDeckSwitcher(
        visible = visible,
        inGame = false,
        cards = cards,
        loading = !locksReady || (loading && cards.isEmpty()),
        hasUsageAccess = hasUsageAccess,
        canCloseApps = canCloseApps,
        snapEnabled = snapEnabled,
        actions = actions,
        returnFocus = true,
    )
}

/**
 * Xbox One 2013–2014 Metro Hero Deck App switcher:
 * - Translucent horizontal band from y=129 to y=951 ([Metro.Colors.NotificationsPanel], or pure black with 1 px
 *   [OledSeparator] rules in OLED mode), leaving top chrome and bottom-right clock space clean.
 * - Centered 858×426 Hero card with full-bleed [TileArt] and [HeroCaption], flanked by dimmed 372×318 prev/next cards
 *   (responsively sized on narrower 4:3 screens).
 * - Flat 240×87 [SwitcherPanelButton] tiles above a dedicated bottom-right classic Xbox 2013 flat colored ABXY footer.
 * - Centered 534-wide [MetroMenu]-style Close confirmation panel with focus defaulting to Cancel.
 */
@Composable
fun HeroDeckSwitcher(
    visible: Boolean,
    inGame: Boolean,
    cards: List<SwitcherCard>,
    loading: Boolean,
    hasUsageAccess: Boolean,
    canCloseApps: Boolean,
    snapEnabled: Boolean,
    actions: SwitcherActions,
    returnFocus: Boolean = !inGame,
) {
    val d = Metro.Dimens
    val sounds = LocalAppGraph.current.sounds
    val rise = with(LocalDensity.current) { Metro.Motion.PanelRise.roundToPx() }
    val inSpec = tween<Float>(Metro.Motion.PanelMs, easing = Metro.Motion.Standard)
    val outSpec = tween<Float>(Metro.Motion.MenuOutMs, easing = Metro.Motion.Standard)

    var selectedIndex by remember { mutableIntStateOf(0) }
    var confirmingCard by remember { mutableStateOf<SwitcherCard?>(null) }
    val heroFocus = remember { FocusRequester() }
    val firstButtonFocus = remember { FocusRequester() }

    // Reset deck position and any lingering dialog whenever the overlay opens fresh.
    LaunchedEffect(visible) {
        if (visible) {
            selectedIndex = 0
            confirmingCard = null
        }
    }

    val count = cards.size
    val clampedIndex = if (count == 0) 0 else selectedIndex.coerceIn(0, count - 1)
    LaunchedEffect(clampedIndex) {
        if (selectedIndex != clampedIndex) selectedIndex = clampedIndex
    }
    val current = cards.getOrNull(clampedIndex)

    // Keep live playtime / relative timestamps aligned to the minute boundary while open.
    val activeSince = current?.activeSinceMs
    val nowMs by produceState(System.currentTimeMillis(), activeSince) {
        while (true) {
            val wait = if (activeSince != null) {
                val elapsed = (System.currentTimeMillis() - activeSince).coerceAtLeast(0L)
                MINUTE_MS - elapsed % MINUTE_MS
            } else {
                MINUTE_MS
            }
            delay(wait)
            value = System.currentTimeMillis()
        }
    }

    // Move focus onto the Hero card as soon as cards arrive or after dismissing Close confirm.
    LaunchedEffect(visible, count > 0, confirmingCard == null) {
        if (!visible || confirmingCard != null) return@LaunchedEffect
        withFrameNanos { }
        FocusQuiet.hush()
        if (count > 0) {
            runCatching { heroFocus.requestFocus() }
        } else {
            runCatching { firstButtonFocus.requestFocus() }
        }
    }

    fun step(delta: Int) {
        if (count <= 1) return
        selectedIndex = Math.floorMod(clampedIndex + delta, count)
        sounds.play(UiSound.FOCUS)
    }

    val canSnapCurrent = snapEnabled && actions.onSnap != null && count > 1 &&
        current != null && current.entry?.rom == null
    val canCloseCurrent = canCloseApps && actions.onCloseApp != null && current != null && current.canClose

    // Intercept system/gesture Back when CloseConfirmDialog is up in the launcher.
    BackHandler(enabled = visible && !inGame && confirmingCard != null) {
        sounds.play(UiSound.BACK)
        confirmingCard = null
    }

    MetroLayer(
        visible = visible,
        onDismiss = {
            if (confirmingCard != null) confirmingCard = null else actions.onDismiss()
        },
        scrim = if (inGame) IN_GAME_SCRIM else Color.Transparent,
        scrimInMs = Metro.Motion.PanelMs,
        scrimOutMs = Metro.Motion.MenuOutMs,
        enter = fadeIn(inSpec) + slideInVertically(tween(Metro.Motion.PanelMs, easing = Metro.Motion.Standard)) { rise },
        exit = fadeOut(outSpec) + slideOutVertically(tween(Metro.Motion.MenuOutMs, easing = Metro.Motion.Standard)) { rise },
        alignment = Alignment.TopStart,
        returnFocus = returnFocus,
    ) { layer ->
        val oled = LocalOled.current
        val safe = LocalSafeInsets.current
        val leftMargin = safe.marginStart(d.LeftMargin)
        val rightMargin = safe.marginEnd(d.LeftMargin)

        Box(Modifier.fillMaxSize()) {
            // --- XBOX ONE 2014 HORIZONTAL BAND (y 129..951) --------------------------------------------------
            Box(
                Modifier
                    .padding(top = d.BackdropTop)
                    .fillMaxWidth()
                    .height(d.BackdropBottom - d.BackdropTop)
                    .background(if (oled) Metro.Colors.Background else Metro.Colors.NotificationsPanel)
                    .then(
                        if (oled) {
                            Modifier.drawBehind {
                                val line = 1.dp.toPx()
                                drawRect(OledSeparator, size = Size(size.width, line))
                                drawRect(OledSeparator, Offset(0f, size.height - line), Size(size.width, line))
                            }
                        } else {
                            Modifier
                        },
                    )
                    // Never allow focus behind CloseConfirmDialog (prevents touch-exit or 1-frame focus leaks).
                    .focusProperties { canFocus = confirmingCard == null }
                    // Hoisted controller shortcuts work whether focus is on the Hero card or the PanelButtons row.
                    // Always consume Y and VIEW so MetroRoot never opens Overlay.Guide over the switcher.
                    .padInput { action ->
                        if (confirmingCard != null) return@padInput false
                        when (action) {
                            PadAction.LB -> { step(-1); true }
                            PadAction.RB -> { step(1); true }
                            PadAction.Y -> {
                                if (canSnapCurrent) actions.onSnap.invoke(current)
                                true
                            }
                            PadAction.X -> {
                                if (canCloseCurrent) confirmingCard = current
                                true
                            }
                            PadAction.VIEW -> true
                            else -> false
                        }
                    }
                    .then(layer),
            ) {
                // Header: "App switcher" (50 Light) + tracked uppercase kicker (20 SemiBold).
                Row(
                    modifier = Modifier
                        .padding(start = leftMargin, end = rightMargin, top = d.PanelTitleTop - d.BackdropTop)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f, fill = false).padding(end = 24.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        BasicText(
                            text = "App switcher",
                            style = Metro.Type.Title,
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (current != null) {
                            Spacer(Modifier.width(36.dp))
                            val detail = when {
                                current.isLocked -> "LOCKED"
                                current.isActive && current.activeSinceMs != null ->
                                    switcherPlaytime(nowMs - current.activeSinceMs)
                                !hasUsageAccess && current.lastUsedMs <= 0L ->
                                    "${current.badge} · METRO RECENTS"
                                else ->
                                    "${current.badge} · ${switcherRelativeTime(nowMs, current.lastUsedMs)}"
                            }
                            BasicText(
                                text = "${clampedIndex + 1} OF $count · $detail",
                                style = Metro.Type.SectionHeader,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).padding(bottom = 8.dp),
                            )
                        }
                    }
                    BasicText(
                        text = if (inGame) "IN GAME" else "DASHBOARD",
                        style = Metro.Type.SectionHeader,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }

                // Center Hero Deck stage (858x426 Hero flanked by responsive stepped neighbors).
                BoxWithConstraints(
                    Modifier
                        .padding(top = DECK_TOP_IN_BAND)
                        .fillMaxWidth()
                        .height(d.HeroHeight + 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        loading -> BasicText(
                            text = "Loading recent apps…",
                            style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary, textAlign = TextAlign.Center),
                            modifier = Modifier.padding(horizontal = leftMargin),
                        )
                        current == null -> BasicText(
                            text = if (hasUsageAccess) "No recent apps yet" else "Launch a game or allow usage access to see recent apps",
                            style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary, textAlign = TextAlign.Center),
                            modifier = Modifier.padding(horizontal = leftMargin),
                        )
                        else -> {
                            val prev = if (count > 2 || (count == 2 && clampedIndex == 1)) {
                                cards[Math.floorMod(clampedIndex - 1, count)]
                            } else {
                                null
                            }
                            val next = if (count > 2 || (count == 2 && clampedIndex == 0)) {
                                cards[(clampedIndex + 1) % count]
                            } else {
                                null
                            }

                            val fullDeckWidth = d.HeroWidth + NEIGHBOR_WIDTH * 2 + NEIGHBOR_GAP * 2
                            val gap = if (maxWidth >= fullDeckWidth) NEIGHBOR_GAP else COMPACT_NEIGHBOR_GAP
                            val neighborWidth = if (maxWidth >= fullDeckWidth) {
                                NEIGHBOR_WIDTH
                            } else {
                                ((maxWidth - d.HeroWidth - gap * 2 - 48.dp) / 2f).coerceIn(MIN_NEIGHBOR_WIDTH, NEIGHBOR_WIDTH)
                            }
                            val neighborHeight = neighborWidth * (NEIGHBOR_HEIGHT.value / NEIGHBOR_WIDTH.value)

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(gap),
                            ) {
                                if (prev != null) {
                                    NeighborDeckCard(
                                        card = prev,
                                        width = neighborWidth,
                                        height = neighborHeight,
                                        onClick = { step(-1) },
                                    )
                                } else {
                                    Spacer(Modifier.width(neighborWidth))
                                }

                                HeroDeckCard(
                                    card = current,
                                    focusRequester = heroFocus,
                                    downFocus = firstButtonFocus,
                                    onCycle = ::step,
                                    onSwitch = { actions.onSwitch(current) },
                                    onClose = if (canCloseCurrent) ({ confirmingCard = current }) else null,
                                )

                                if (next != null) {
                                    NeighborDeckCard(
                                        card = next,
                                        width = neighborWidth,
                                        height = neighborHeight,
                                        onClick = { step(1) },
                                    )
                                } else {
                                    Spacer(Modifier.width(neighborWidth))
                                }
                            }
                        }
                    }
                }

                // Flat Metro PanelButtons row — responsive width so 5–6 buttons never clip on 16:9, 16:10, or 4:3.
                val buttonSpecs = buildList {
                    if (current != null) {
                        add(
                            PanelButtonSpec(
                                label = if (current.isActive && inGame) "Resume" else "Switch",
                                primary = true,
                                onClick = { actions.onSwitch(current) },
                            ),
                        )
                    }
                    if (canSnapCurrent) {
                        add(PanelButtonSpec("Side by side", primary = false) { actions.onSnap.invoke(current) })
                    }
                    if (canCloseCurrent) {
                        add(PanelButtonSpec("Close app", primary = false) { confirmingCard = current })
                    }
                    if (!hasUsageAccess) {
                        add(PanelButtonSpec("Usage access", primary = current == null, onClick = actions.onAllowUsageAccess))
                    }
                    if (inGame && actions.onHome != null) {
                        add(PanelButtonSpec("Home", primary = false, onClick = actions.onHome))
                    }
                    add(PanelButtonSpec("Quick settings", primary = false, onClick = actions.onQuickSettings))
                }

                BoxWithConstraints(
                    Modifier
                        .padding(start = leftMargin, end = rightMargin, top = PANEL_BUTTONS_TOP_IN_BAND)
                        .fillMaxWidth(),
                ) {
                    val countBtns = buttonSpecs.size.coerceAtLeast(1)
                    val buttonWidth = minOf(
                        d.PanelButtonWidth,
                        (maxWidth - d.TileGap * (countBtns - 1)) / countBtns,
                    ).coerceAtLeast(MIN_BUTTON_WIDTH)

                    Row(horizontalArrangement = Arrangement.spacedBy(d.TileGap)) {
                        buttonSpecs.forEachIndexed { idx, spec ->
                            SwitcherPanelButton(
                                label = spec.label,
                                primary = spec.primary,
                                width = buttonWidth,
                                modifier = Modifier
                                    .then(if (idx == 0) Modifier.focusRequester(firstButtonFocus) else Modifier)
                                    .focusProperties { if (current != null) up = heroFocus },
                                onClick = spec.onClick,
                            )
                        }
                    }
                }

                // Dedicated bottom-right classic Xbox 2013 flat colored ABXY legend strip (never collides with buttons or clock).
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = rightMargin, bottom = LEGEND_BOTTOM_IN_BAND),
                ) {
                    Xbox2013Legend(
                        primaryLabel = if (current?.isActive == true && inGame) "Resume" else "Switch",
                        showPrimary = current != null,
                        showSnap = canSnapCurrent,
                        showClose = canCloseCurrent,
                    )
                }
            }

            // --- CENTERED 534dp METROMENU CLOSE CONFIRMATION -------------------------------------------------
            val target = confirmingCard
            if (target != null) {
                CloseConfirmDialog(
                    card = target,
                    onCancel = { confirmingCard = null },
                    onConfirm = {
                        confirmingCard = null
                        actions.onCloseApp?.invoke(target)
                    },
                )
            }
        }
    }
}

private data class PanelButtonSpec(
    val label: String,
    val primary: Boolean,
    val onClick: () -> Unit,
)

/**
 * The centered 858×426 Hero card: full-bleed [TileArt] (or [PackageIcon] fallback for unindexed apps), authentic
 * [HeroCaption], outside 3 px white focus frame, and non-repeating Left/Right deck cycling.
 */
@Composable
private fun HeroDeckCard(
    card: SwitcherCard,
    focusRequester: FocusRequester,
    downFocus: FocusRequester,
    onCycle: (Int) -> Unit,
    onSwitch: () -> Unit,
    onClose: (() -> Unit)?,
) {
    val d = Metro.Dimens
    val art = LocalAppGraph.current.art
    val placeholder = artPlaceholder()
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    val loadedArt by produceState<Pair<AppKey, TileArt>?>(null, card.entry?.key, card.isLocked, sizePx) {
        if (card.isLocked) {
            value = null
            return@produceState
        }
        val entry = card.entry ?: return@produceState
        if (sizePx.width <= 0 || sizePx.height <= 0) return@produceState
        try {
            value = entry.key to art.load(entry.key, sizePx.width, sizePx.height)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    val tileArt = loadedArt?.takeIf { it.first == card.entry?.key }?.second

    Box(
        Modifier
            .size(d.HeroWidth, d.HeroHeight)
            .onSizeChanged { sizePx = it }
            .focusProperties { down = downFocus }
            .onPreviewKeyEvent { e ->
                val native = e.nativeKeyEvent
                when (native.keyCode) {
                    NativeKeyEvent.KEYCODE_DPAD_LEFT, NativeKeyEvent.KEYCODE_BUTTON_L1 -> {
                        if (native.action == NativeKeyEvent.ACTION_DOWN && native.repeatCount == 0) onCycle(-1)
                        true
                    }
                    NativeKeyEvent.KEYCODE_DPAD_RIGHT, NativeKeyEvent.KEYCODE_BUTTON_R1 -> {
                        if (native.action == NativeKeyEvent.ACTION_DOWN && native.repeatCount == 0) onCycle(1)
                        true
                    }
                    else -> false
                }
            }
            .then(
                rememberMetroInput(
                    onClick = onSwitch,
                    onX = onClose,
                    focusRequester = focusRequester,
                    clickSound = UiSound.LAUNCH,
                    frame = FrameStyle.Outside,
                    pressScale = true,
                ),
            )
            .clipToBounds()
            .background(if (card.isLocked) placeholder else tileArt?.backgroundColor ?: placeholder),
    ) {
        SwitcherArtSurface(card = card, tileArt = tileArt, iconSize = 144.dp)
        HeroCaption(card.label)
    }
}

/** Dimmed stepped prev/next card; art is dimmed to 40% while its label remains legible at 78%. */
@Composable
private fun NeighborDeckCard(card: SwitcherCard, width: Dp, height: Dp, onClick: () -> Unit) {
    val art = LocalAppGraph.current.art
    val placeholder = artPlaceholder()
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    val loadedArt by produceState<Pair<AppKey, TileArt>?>(null, card.entry?.key, card.isLocked, sizePx) {
        if (card.isLocked) {
            value = null
            return@produceState
        }
        val entry = card.entry ?: return@produceState
        if (sizePx.width <= 0 || sizePx.height <= 0) return@produceState
        try {
            value = entry.key to art.load(entry.key, sizePx.width, sizePx.height)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    val tileArt = loadedArt?.takeIf { it.first == card.entry?.key }?.second

    Box(
        Modifier
            .size(width, height)
            .onSizeChanged { sizePx = it }
            .focusProperties { canFocus = false }
            .pointerInput(card.id) { detectTapGestures { onClick() } }
            .clipToBounds()
            .background(placeholder),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .alpha(NEIGHBOR_ART_ALPHA)
                .background(if (card.isLocked) placeholder else tileArt?.backgroundColor ?: placeholder),
        ) {
            SwitcherArtSurface(
                card = card,
                tileArt = tileArt,
                iconSize = 104.dp * (height / NEIGHBOR_HEIGHT),
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(NeighborScrim)
                .padding(
                    start = Metro.Dimens.TileLabelStart,
                    end = Metro.Dimens.TileLabelStart,
                    top = 24.dp,
                    bottom = Metro.Dimens.TileLabelBottom,
                ),
        ) {
            BasicText(
                text = card.label,
                style = Metro.Type.TileLabel.copy(color = Color.White.copy(alpha = NEIGHBOR_LABEL_ALPHA)),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SwitcherArtSurface(card: SwitcherCard, tileArt: TileArt?, iconSize: Dp) {
    if (card.isLocked) {
        Box(Modifier.fillMaxSize().padding(bottom = 48.dp), contentAlignment = Alignment.Center) {
            Image(
                imageVector = MetroIcons.Lock,
                contentDescription = "Locked",
                colorFilter = ColorFilter.tint(Metro.Colors.TextSecondary),
                modifier = Modifier.size(64.dp),
            )
        }
        return
    }
    if (tileArt != null) {
        val banner = tileArt.banner
        if (banner != null) {
            Image(
                bitmap = banner,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            return
        }
        val bg = tileArt.background
        if (bg != null) {
            Image(
                bitmap = bg,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Image(
            bitmap = tileArt.foreground,
            contentDescription = null,
            contentScale = ContentScale.None,
            alignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
        )
    } else if (card.entry == null && card.packageName.isNotBlank()) {
        // Only fall back to raw PackageIcon for unindexed usage-only apps (avoids flashing an emulator icon on ROMs).
        Box(Modifier.fillMaxSize().padding(bottom = 48.dp), contentAlignment = Alignment.Center) {
            PackageIcon(card.packageName, iconSize)
        }
    }
}

/** Flat Metro button below the Hero (matching NotificationCenterFlyout's PanelButton). */
@Composable
private fun SwitcherPanelButton(
    label: String,
    primary: Boolean,
    width: Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = LocalAccent.current
    val fill = if (primary) accent else Metro.Colors.NotificationButton
    val contentColor = if (primary) contentOnAccent(accent) else Metro.Colors.TextPrimary
    Box(
        modifier
            .size(width, Metro.Dimens.PanelButtonHeight)
            .then(rememberMetroInput(onClick = onClick, frame = FrameStyle.Inside, pressScale = false))
            .background(fill),
    ) {
        BasicText(
            text = label,
            style = Metro.Type.MenuLabel.copy(color = contentColor),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = Metro.Dimens.TileLabelStart,
                    end = Metro.Dimens.TileLabelStart,
                    bottom = Metro.Dimens.TileLabelBottom,
                ),
        )
    }
}

/** Classic Xbox 2013 flat colored ABXY dots in the dedicated bottom-right band footer. */
@Composable
private fun Xbox2013Legend(
    primaryLabel: String,
    showPrimary: Boolean,
    showSnap: Boolean,
    showClose: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        if (showPrimary) XboxDotHint("A", XboxGreen, Color.White, primaryLabel)
        if (showSnap) XboxDotHint("Y", XboxYellow, Color.Black, "Side by side")
        if (showClose) XboxDotHint("X", XboxBlue, Color.White, "Close")
        XboxDotHint("B", XboxRed, Color.White, "Back")
    }
}

@Composable
private fun XboxDotHint(letter: String, dotColor: Color, letterColor: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(dotColor),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = letter,
                style = Metro.Type.ListTitle.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = letterColor,
                ),
                maxLines = 1,
                softWrap = false,
            )
        }
        BasicText(
            text = label,
            style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Centered 534-wide [app.metro.launcher.ui.components.MetroMenu]-style Close confirmation.
 * Focus always lands on the solid-accent Cancel block first so a stray A press never kills unsaved progress.
 */
@Composable
private fun CloseConfirmDialog(
    card: SwitcherCard,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val oled = LocalOled.current
    val accent = LocalAccent.current
    val cancelFocus = remember { FocusRequester() }
    val sounds = LocalAppGraph.current.sounds

    LaunchedEffect(card.id) {
        withFrameNanos { }
        FocusQuiet.hush()
        runCatching { cancelFocus.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Metro.Colors.MenuScrim)
            .pointerInput(Unit) { detectTapGestures { onCancel() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(Metro.Dimens.MenuWidth)
                .background(if (oled) Metro.Colors.Background else Metro.Colors.MenuPanel)
                .then(if (oled) Modifier.border(1.dp, OledSeparator) else Modifier)
                .pointerInput(Unit) { detectTapGestures { } }
                .padInput { action ->
                    when (action) {
                        PadAction.BACK -> {
                            sounds.play(UiSound.BACK)
                            onCancel()
                            true
                        }
                        // Consume stray shortcuts so MetroRoot never opens Guide behind/over the dialog.
                        PadAction.Y, PadAction.X, PadAction.VIEW, PadAction.MENU -> true
                        else -> false
                    }
                }
                .focusProperties {
                    onExit = { if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange() }
                }
                .focusGroup(),
        ) {
            MenuTitleBlock("Close ${card.label}?", "Unsaved progress is lost.")
            MenuRowLayout(
                icon = MetroIcons.Trash,
                label = "Close app",
                height = Metro.Dimens.MenuRowHeight,
                fill = Metro.Colors.MenuRow,
                input = rememberMetroInput(onClick = onConfirm, frame = FrameStyle.Inside, pressScale = false),
            )
            Spacer(Modifier.height(Metro.Dimens.MenuAccentGap))
            Box(Modifier.fillMaxWidth().background(accent)) {
                MenuRowLayout(
                    icon = MetroIcons.Back,
                    label = "Cancel",
                    height = Metro.Dimens.MenuAccentPitch,
                    fill = Color.Transparent,
                    input = rememberMetroInput(
                        onClick = onCancel,
                        focusRequester = cancelFocus,
                        frame = FrameStyle.Inside,
                        pressScale = false,
                    ),
                    content = contentOnAccent(accent),
                )
            }
        }
    }
}

private val DECK_TOP_IN_BAND = 136.dp
private val PANEL_BUTTONS_TOP_IN_BAND = 668.dp
private val LEGEND_BOTTOM_IN_BAND = 16.dp
private val NEIGHBOR_WIDTH = 372.dp
private val NEIGHBOR_HEIGHT = 318.dp
private val MIN_NEIGHBOR_WIDTH = 180.dp
private val NEIGHBOR_GAP = 36.dp
private val COMPACT_NEIGHBOR_GAP = 24.dp
private val MIN_BUTTON_WIDTH = 168.dp
private const val NEIGHBOR_ART_ALPHA = 0.40f
private const val NEIGHBOR_LABEL_ALPHA = 0.78f
private const val MINUTE_MS = 60_000L

private val IN_GAME_SCRIM = Color(0x73000000)
private val NeighborScrim = Brush.verticalGradient(listOf(Color.Transparent, Color(0xC7000000)))

// Classic Xbox 2013 flat ABXY colors (bottom-right legend only).
private val XboxGreen = Color(0xFF107C10)
private val XboxRed = Color(0xFFE81123)
private val XboxBlue = Color(0xFF0063B1)
private val XboxYellow = Color(0xFFFFB900)

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun HeroDeckSwitcherPreview() = PreviewHost {
    val now = System.currentTimeMillis()
    val cards = listOf(
        SwitcherCard("1", "com.example.starfall", "Starfall", null, isActive = true, lastUsedMs = now - 4_320_000L, activeSinceMs = now - 4_320_000L, badge = "PLAYING NOW"),
        SwitcherCard("2", "com.example.kartrush", "Kart Rush", null, isActive = false, lastUsedMs = now - 1_080_000L, activeSinceMs = null, badge = "GAME"),
        SwitcherCard("3", "com.example.spotify", "Spotify", null, isActive = false, lastUsedMs = now - 3_000_000L, activeSinceMs = null, badge = "APP"),
    )
    HeroDeckSwitcher(
        visible = true,
        inGame = true,
        cards = cards,
        loading = false,
        hasUsageAccess = true,
        canCloseApps = true,
        snapEnabled = true,
        actions = SwitcherActions({}, {}, {}, {}, {}, {}, {}),
        returnFocus = false,
    )
}
