package app.metro.launcher.ui.guide

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.metro.launcher.ui.components.OledSeparator
import app.metro.launcher.ui.theme.LocalOled
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.MetroNotification
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.PadAction
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.MetroLayer
import app.metro.launcher.ui.components.PackageIcon
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.ui.theme.marginEnd
import app.metro.launcher.ui.theme.marginStart
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * The notifications panel: a band over the dashboard (y 129–951) with the title, one scrolling row of 426 cards and
 * the Close / Clear all buttons. On a card A (its "Open" footer, or a tap on the card) opens the notification and
 * closes the panel, X dismisses it when clearable; Y anywhere dismisses all clearable ones. Without notification
 * access the panel offers to grant it.
 */
@Composable
fun NotificationCenterFlyout(visible: Boolean = true, onEvent: (NavEvent) -> Unit) {
    val center = LocalAppGraph.current.notifications
    val bridge = app.metro.launcher.unified.LocalUnifiedBridge.current
    val hideBodyFlow = remember(bridge?.phoneGraph) {
        val pg = bridge?.phoneGraph
        if (pg != null) {
            combine(pg.settings.loaded, pg.settings.prefs) { loaded, p -> !loaded || p.hideNotificationBody }.distinctUntilChanged()
        } else {
            flowOf(false)
        }
    }
    val initialHideBody = remember(bridge?.phoneGraph) {
        val pg = bridge?.phoneGraph
        pg != null && (!pg.settings.loaded.value || pg.settings.prefs.value.hideNotificationBody)
    }
    val hideBody by hideBodyFlow.collectAsStateWithLifecycle(initialValue = initialHideBody)
    val resume = rememberResumeTick()
    val hasAccess = remember(resume) { center.hasAccess }
    val items by center.items.collectAsStateWithLifecycle()
    val close = { onEvent(NavEvent.CloseOverlay) }
    NotificationPanel(
        visible = visible,
        hasAccess = hasAccess,
        items = items,
        hideBody = hideBody,
        onClose = close,
        onOpen = { key ->
            center.open(key)
            close()
        },
        onDismiss = center::dismiss,
        onDismissAll = center::dismissAll,
        onGrantAccess = center::openAccessSettings,
    )
}

@Composable
private fun NotificationPanel(
    visible: Boolean,
    hasAccess: Boolean,
    items: List<MetroNotification>,
    hideBody: Boolean = false,
    onClose: () -> Unit,
    onOpen: (key: String) -> Unit,
    onDismiss: (key: String) -> Unit,
    onDismissAll: () -> Unit,
    onGrantAccess: () -> Unit,
) {
    val d = Metro.Dimens
    val rise = with(LocalDensity.current) { Metro.Motion.PanelRise.roundToPx() }
    val inSpec = tween<Float>(Metro.Motion.PanelMs, easing = Metro.Motion.Standard)
    val outSpec = tween<Float>(Metro.Motion.MenuOutMs, easing = Metro.Motion.Standard)
    val now = remember(items) { System.currentTimeMillis() }
    val anyClearable = items.any { it.clearable }

    // A dismissed card takes focus with it; hand it to the remaining cards, or to Close when none are left. Only
    // when the list shrank and focus left the panel, so a notification cancelled elsewhere never moves focus.
    val cards = remember { FocusRequester() }
    val closeButton = remember { FocusRequester() }
    val watch = remember { PanelFocusWatch(items.size) }
    LaunchedEffect(items.size) {
        val shrank = items.size < watch.count
        watch.count = items.size
        if (!shrank) return@LaunchedEffect
        withFrameNanos { }
        if (!watch.focusInside && visible) {
            FocusQuiet.hush()
            runCatching { if (items.isNotEmpty()) cards.requestFocus(FocusDirection.Enter) else closeButton.requestFocus() }
        }
    }

    MetroLayer(
        visible = visible,
        onDismiss = onClose,
        scrim = Color.Transparent,
        scrimInMs = Metro.Motion.PanelMs,
        scrimOutMs = Metro.Motion.MenuOutMs,
        enter = fadeIn(inSpec) + slideInVertically(tween(Metro.Motion.PanelMs, easing = Metro.Motion.Standard)) { rise },
        exit = fadeOut(outSpec) + slideOutVertically(tween(Metro.Motion.MenuOutMs, easing = Metro.Motion.Standard)) { rise },
        alignment = Alignment.TopStart,
    ) { layer ->
        val oled = LocalOled.current
        val safe = LocalSafeInsets.current
        val leftMargin = safe.marginStart(d.LeftMargin)
        val rightMargin = safe.marginEnd(d.LeftMargin)
        Box(
            Modifier
                // Outside the band (chrome above, clock below) taps reach the transparent scrim and close the panel.
                .padding(top = d.BackdropTop)
                .fillMaxWidth()
                .height(d.BackdropBottom - d.BackdropTop)
                // OLED: pure black with 1 px edges, like MetroFlyout.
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
                .onFocusChanged { watch.focusInside = it.hasFocus }
                .then(layer),
        ) {
            BasicText(
                text = "Notifications",
                style = Metro.Type.Title,
                maxLines = 1,
                modifier = Modifier.padding(start = leftMargin, top = d.PanelTitleTop - d.BackdropTop),
            )
            val rowTop = d.GridTop - d.BackdropTop
            when {
                !hasAccess -> PanelNote("Metro needs notification access to show your notifications here.", rowTop, leftMargin, rightMargin)
                items.isEmpty() -> PanelNote("No new notifications", rowTop, leftMargin, rightMargin)
                else -> LazyRow(
                    modifier = Modifier
                        .offset(y = rowTop)
                        .fillMaxWidth()
                        .height(d.NotificationCard)
                        .focusRequester(cards),
                    contentPadding = PaddingValues(start = leftMargin, end = rightMargin),
                    horizontalArrangement = Arrangement.spacedBy(d.TileGap),
                ) {
                    items(items, key = { it.key }) { n ->
                        NotificationCard(
                            n = n,
                            now = now,
                            hideBody = hideBody,
                            onOpen = { onOpen(n.key) },
                            onDismiss = if (n.clearable) ({ onDismiss(n.key) }) else null,
                        )
                    }
                }
            }
            Row(
                Modifier.padding(start = leftMargin, top = d.PanelButtonsTop - d.BackdropTop),
                horizontalArrangement = Arrangement.spacedBy(d.PanelSecondButtonX - d.LeftMargin - d.PanelButtonWidth),
            ) {
                PanelButton("Close", Modifier.focusRequester(closeButton), onClose)
                when {
                    !hasAccess -> PanelButton("Allow access", Modifier, onGrantAccess)
                    anyClearable -> PanelButton("Clear all", Modifier, onDismissAll)
                }
            }
        }
    }
}

/** 426×426 card: a 102 header (66 icon, title, app and age), up to four body lines, and the focusable "Open" footer. */
@Composable
private fun NotificationCard(n: MetroNotification, now: Long, hideBody: Boolean = false, onOpen: () -> Unit, onDismiss: (() -> Unit)?) {
    val d = Metro.Dimens
    val open by rememberUpdatedState(onOpen)
    Column(Modifier.size(d.NotificationCard).background(Metro.Colors.NotificationCard)) {
        Column(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) { detectTapGestures { open() } }) {
            Row(Modifier.fillMaxWidth().height(d.NotificationCardHeader), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width((d.NotificationCardHeader - d.NotificationCardIcon) / 2))
                PackageIcon(n.packageName, d.NotificationCardIcon)
                Column(Modifier.weight(1f).padding(horizontal = d.TileLabelStart)) {
                    BasicText(
                        text = n.title.ifBlank { n.appLabel },
                        style = Metro.Type.ListTitle,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        text = "${n.appLabel} · ${relativeTime(now, n.postTime)}",
                        style = Metro.Type.ListSubLine,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!hideBody && n.text.isNotBlank()) {
                BasicText(
                    text = n.text,
                    style = Metro.Type.TileLabel,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = d.TileLabelStart),
                )
            } else if (hideBody) {
                BasicText(
                    text = "New notification",
                    style = Metro.Type.TileLabel.copy(color = Metro.Colors.TextSecondary),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = d.TileLabelStart),
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(d.NotificationCardFooter)
                .then(rememberMetroInput(onClick = onOpen, onX = onDismiss, frame = FrameStyle.Inside, pressScale = false)),
        ) {
            BasicText(
                text = "Open",
                style = Metro.Type.MenuLabel,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = d.TileLabelStart),
            )
        }
    }
}

/** 240×87 button under the cards, label at the bottom-left like a tile label. */
@Composable
private fun PanelButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(Metro.Dimens.PanelButtonWidth, Metro.Dimens.PanelButtonHeight)
            .then(rememberMetroInput(onClick = onClick, frame = FrameStyle.Inside, pressScale = false))
            .background(Metro.Colors.NotificationButton),
    ) {
        BasicText(
            text = label,
            style = Metro.Type.MenuLabel,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = Metro.Dimens.TileLabelStart, end = Metro.Dimens.TileLabelStart, bottom = Metro.Dimens.TileLabelBottom),
        )
    }
}

/** Panel bookkeeping that must not trigger recomposition. */
private class PanelFocusWatch(var count: Int) {
    var focusInside = false
}

@Composable
private fun PanelNote(text: String, top: Dp, start: Dp = Metro.Dimens.LeftMargin, end: Dp = Metro.Dimens.LeftMargin) {
    BasicText(
        text = text,
        style = Metro.Type.MenuLabel.copy(color = Metro.Colors.TextSecondary),
        modifier = Modifier.padding(start = start, end = end, top = top),
    )
}

/** "now", "5 min", "3 h", "2 d". Future timestamps read as "now". */
private fun relativeTime(nowMs: Long, thenMs: Long): String {
    val minutes = (nowMs - thenMs) / 60_000
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "$minutes min"
        minutes < 60 * 24 -> "${minutes / 60} h"
        else -> "${minutes / (60 * 24)} d"
    }
}

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun NotificationPanelPreview() = PreviewHost {
    val now = System.currentTimeMillis()
    val items = listOf(
        MetroNotification("1", "com.example.chrome", "Chrome", "Download complete", "metro-2026.12.1.apk", now - 120_000, true),
        MetroNotification(
            "2", "com.example.spotify", "Spotify", "Now playing", "A long notification body that wraps over several " +
                "lines of the card so the four-line limit and the ellipsis show in the preview.", now - 3_600_000, false,
        ),
        MetroNotification("3", "com.example.youtube", "YouTube", "", "New video from a channel you follow", now - 86_400_000, true),
        MetroNotification("4", "com.example.files", "Files", "Storage almost full", "Free up space", now - 300_000, true),
        MetroNotification("5", "com.example.starrunner", "Star Runner", "Update ready", "Restart to install", now, true),
    )
    NotificationPanel(
        visible = true, hasAccess = true, items = items,
        onClose = {}, onOpen = {}, onDismiss = {}, onDismissAll = {}, onGrantAccess = {},
    )
}

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun NotificationPanelNoAccessPreview() = PreviewHost {
    NotificationPanel(
        visible = true, hasAccess = false, items = emptyList(),
        onClose = {}, onOpen = {}, onDismiss = {}, onDismissAll = {}, onGrantAccess = {},
    )
}
