package app.metro.launcher.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.MetroIcons
import app.metro.launcher.ui.components.MetroMark
import app.metro.launcher.ui.components.MetroTile
import app.metro.launcher.ui.components.contentOnAccent
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.ui.theme.marginEnd
import app.metro.launcher.ui.theme.marginStart

/**
 * Dashboard chrome over the strip: at the top-left the notification square (accent, bell or count; A → [onNotifications])
 * and the profile picture joined to its score chip (A → [ChromeState.onProfile]); the mark at the top-right; battery and
 * clock at the bottom-right. Right-hand items are placed from the right edge, so wider screens keep the spacing.
 */
@Composable
internal fun BoxScope.Chrome(
    chrome: ChromeState,
    onNotifications: () -> Unit,
    downTarget: () -> FocusRequester = { FocusRequester.Default },
) {
    val d = Metro.Dimens
    val safe = LocalSafeInsets.current
    Row(
        Modifier.offset(safe.marginStart(d.LeftMargin), d.ChromeTop).height(d.ChromeSquare),
        horizontalArrangement = Arrangement.spacedBy(d.ChromeGap),
    ) {
        if (chrome.showNotifications) NotificationSquare(onNotifications, downTarget)
        ProfileChip(chrome, downTarget)
    }
    MetroMark(
        Modifier
            .align(Alignment.TopEnd)
            .padding(
                top = d.MarkCenterY - d.MarkDiameter / 2,
                end = safe.marginEnd(d.DesignWidth - d.MarkCenterX - d.MarkDiameter / 2),
            ),
    )
    ClockAndBattery(
        Modifier
            .align(Alignment.BottomEnd)
            .padding(
                bottom = (d.DesignHeight - d.ClockTop - 36.dp).coerceAtLeast(36.dp),
                end = safe.marginEnd(d.DesignWidth - d.ClockRight),
            ),
    )
}

@Composable
private fun NotificationSquare(onClick: () -> Unit, downTarget: () -> FocusRequester) {
    val items by LocalAppGraph.current.notifications.items.collectAsStateWithLifecycle()
    val count = items.size
    val onAccent = contentOnAccent(LocalAccent.current)
    MetroTile(
        modifier = Modifier
            .size(Metro.Dimens.ChromeSquare)
            .focusProperties { down = downTarget() }
            .testTag(TAG_NOTIFICATIONS),
        label = null,
        onClick = onClick,
        seeThrough = false,
    ) {
        if (count == 0) {
            Image(
                imageVector = MetroIcons.Bell,
                contentDescription = "Notifications",
                colorFilter = ColorFilter.tint(onAccent),
                modifier = Modifier.align(Alignment.Center).size(30.dp),
            )
        } else {
            BasicText(
                text = if (count > 99) "99+" else count.toString(),
                style = Metro.Type.ListTitle.copy(color = onAccent, textAlign = TextAlign.Center),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

/** Picture (or monogram) and, joined to it, the chip with "◆ score" or the profile name. One focus target. */
@Composable
private fun ProfileChip(chrome: ChromeState, downTarget: () -> FocusRequester) {
    val d = Metro.Dimens
    val accentDark = Metro.Colors.accentDark(LocalAccent.current)
    val onAccent = contentOnAccent(accentDark)
    val chipText = chrome.score?.let { "◆ $it" } ?: chrome.profileName.takeIf { it.isNotBlank() }
    Row(
        Modifier
            .height(d.ChromeSquare)
            .focusProperties { down = downTarget() }
            .testTag(TAG_PROFILE)
            .then(rememberMetroInput(onClick = chrome.onProfile, frame = FrameStyle.Outside, pressScale = false)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(d.ChromeSquare).background(accentDark), contentAlignment = Alignment.Center) {
            val picture = chrome.picture
            val initial = chrome.profileName.trim().firstOrNull()?.uppercaseChar()
            when {
                picture != null -> Image(picture, null, Modifier.size(d.ChromeSquare), contentScale = ContentScale.Crop)
                initial != null -> BasicText(
                    initial.toString(),
                    style = Metro.Type.MenuTitle.copy(color = onAccent),
                    maxLines = 1,
                    softWrap = false,
                )
                else -> Image(
                    imageVector = MetroIcons.Profile,
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(onAccent),
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        if (chipText != null) {
            Box(
                Modifier.fillMaxHeight().background(accentDark).padding(horizontal = d.ScoreChipPadding),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicText(
                    chipText,
                    style = Metro.Type.ListTitle.copy(color = onAccent),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 260.dp),
                )
            }
        }
    }
}

@Composable
private fun ClockAndBattery(modifier: Modifier) {
    val status by LocalAppGraph.current.status.status.collectAsStateWithLifecycle()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (status.charging) {
            BoltGlyph(Modifier.size(12.dp, 20.dp))
            Spacer(Modifier.width(6.dp))
        }
        BatteryGlyph(status.batteryPercent, status.charging, Modifier.size(32.dp, 16.dp))
        Spacer(Modifier.width(8.dp))
        BasicText(
            text = "${status.batteryPercent}%",
            style = Metro.Type.TileLabel.copy(color = Metro.Colors.TextSecondary),
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(Metro.Dimens.ClockBatteryGap))
        BasicText(text = status.timeText, style = Metro.Type.Clock, maxLines = 1, softWrap = false, modifier = Modifier.testTag(TAG_CLOCK))
    }
}

/** Battery outline with a fill proportional to [percent]; red when low and not charging. */
@Composable
private fun BatteryGlyph(percent: Int, charging: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 2.dp.toPx()
        val nub = 3.dp.toPx()
        val bodyWidth = size.width - nub
        drawRect(
            color = Metro.Colors.TextPrimary,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(bodyWidth - stroke, size.height - stroke),
            style = Stroke(stroke),
        )
        drawRect(color = Metro.Colors.TextPrimary, topLeft = Offset(bodyWidth, size.height * 0.3f), size = Size(nub, size.height * 0.4f))
        val inset = stroke * 2
        val fill = (bodyWidth - 2 * inset) * percent.coerceIn(0, 100) / 100f
        drawRect(
            color = if (percent <= LOW_BATTERY && !charging) LowBattery else Metro.Colors.TextPrimary,
            topLeft = Offset(inset, inset),
            size = Size(fill, size.height - 2 * inset),
        )
    }
}

/** Charging lightning bolt. */
@Composable
private fun BoltGlyph(modifier: Modifier = Modifier) {
    Box(
        modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val bolt = Path().apply {
                moveTo(0.65f * w, 0f)
                lineTo(0.05f * w, 0.58f * h)
                lineTo(0.45f * w, 0.58f * h)
                lineTo(0.3f * w, h)
                lineTo(0.95f * w, 0.4f * h)
                lineTo(0.55f * w, 0.4f * h)
                lineTo(0.75f * w, 0f)
                close()
            }
            onDrawBehind { drawPath(bolt, Metro.Colors.TextPrimary) }
        },
    )
}

internal const val TAG_NOTIFICATIONS = "chrome-notifications"
internal const val TAG_PROFILE = "chrome-profile"
internal const val TAG_CLOCK = "clock"
private const val LOW_BATTERY = 15
private val LowBattery = Color(0xFFE81123)
