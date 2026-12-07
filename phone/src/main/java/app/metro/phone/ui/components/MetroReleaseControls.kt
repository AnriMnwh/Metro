package app.metro.phone.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.metro.core.ui.contentOnSurface
import app.metro.phone.ui.theme.LocalPhoneColors
import app.metro.phone.ui.theme.PhoneType

/**
 * Authentic Windows Phone 8.1 / Metro animated toggle switch:
 * crisp 46×22dp bordered track with a spring-animated thumb block and accent fill when ON.
 */
@Composable
fun MetroToggleSwitch(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 560f),
        label = "metroToggle",
    )
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 24.dp)
            .border(
                width = 2.dp,
                color = if (checked) scheme.accent else scheme.textSecondary.copy(alpha = 0.75f),
            )
            .background(if (checked) scheme.accent else Color.Transparent)
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(width = 18.dp, height = 18.dp)
                .background(if (checked) contentOnSurface(scheme.accent) else scheme.textPrimary),
        )
    }
}

/**
 * Frameless Windows Phone / Metro section container: typography and crisp hairline rhythm on the canvas
 * instead of heavy boxed Android cards.
 */
@Composable
fun MetroSettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}

@Composable
fun MetroHairlineDivider(modifier: Modifier = Modifier) {
    val scheme = LocalPhoneColors.current
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(scheme.divider),
    )
}

/**
 * Full-width segmented control for 2–4 mutually exclusive choices (e.g., Dark / Light, Large / Balanced / Compact).
 * Clean filled surface with solid accent active segment — no harsh wireframe borders.
 */
@Composable
fun <T> MetroSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(scheme.surface)
            .border(1.dp, scheme.divider)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((value, label) in options) {
            val isSel = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 42.dp)
                    .background(if (isSel) scheme.accent else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = label,
                    style = (if (isSel) PhoneType.BodyBold else PhoneType.Caption).copy(
                        color = if (isSel) contentOnSurface(scheme.accent) else scheme.textSecondary,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Structured radio option row inside a [MetroSettingsCard]:
 * left accent bar when selected, bold title, plain-English subtitle, and crisp check indicator.
 */
@Composable
fun MetroRadioOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = LocalPhoneColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 58.dp)
            .background(if (selected) scheme.accent.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(40.dp)
                .background(if (selected) scheme.accent else Color.Transparent),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                text = title,
                style = (if (selected) PhoneType.BodyBold else PhoneType.Body).copy(color = scheme.textPrimary),
            )
            BasicText(
                text = subtitle,
                style = PhoneType.Caption.copy(color = scheme.textSecondary),
            )
        }
        if (selected) {
            BasicText(
                text = "✓",
                style = PhoneType.BodyBold.copy(color = scheme.accent),
                modifier = Modifier.padding(end = 16.dp),
            )
        }
    }
}

/**
 * Interactive touch-and-drag Windows Phone / Metro continuous slider.
 * Tap anywhere or drag smoothly along the track — replaces clunky `[-] [+] ` steppers.
 */
@Composable
fun MetroSliderRow(
    label: String,
    valueText: String,
    fraction: Float,
    onFractionChange: (Float) -> Unit,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    val clamped = fraction.coerceIn(0f, 1f)
    val animatedFrac by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(70),
        label = "sliderFrac",
    )
    val latestOnChange by rememberUpdatedState(onFractionChange)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(label, style = PhoneType.Body.copy(color = scheme.textPrimary))
                if (subtitle != null) {
                    BasicText(subtitle, style = PhoneType.Caption.copy(color = scheme.textMuted))
                }
            }
            BasicText(valueText, style = PhoneType.BodyBold.copy(color = scheme.accent))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .onSizeChanged { if (it.width > 0) trackWidthPx = it.width.toFloat() }
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        latestOnChange((pos.x / trackWidthPx).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        latestOnChange((change.position.x / trackWidthPx).coerceIn(0f, 1f))
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            // Track background
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(scheme.divider),
            )
            // Filled progress
            Box(
                Modifier
                    .fillMaxWidth(animatedFrac.coerceIn(0.01f, 1f))
                    .height(4.dp)
                    .background(scheme.accent),
            )
            // Crisp WP 8.1 vertical thumb block
            Box(
                Modifier
                    .fillMaxWidth(animatedFrac.coerceIn(0f, 1f))
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier
                        .size(width = 10.dp, height = 22.dp)
                        .background(scheme.textPrimary)
                        .border(1.5.dp, scheme.accent),
                )
            }
        }
    }
}

/**
 * Clean action/button row for primary or secondary buttons inside Settings (replaces raw 1.5dp white wireframes).
 */
@Composable
fun MetroActionButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = LocalPhoneColors.current
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .background(if (primary) scheme.accent else scheme.surfaceSubtle)
            .border(1.dp, if (primary) scheme.accent else scheme.divider)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = text,
            style = (if (primary) PhoneType.BodyBold else PhoneType.Body).copy(
                color = if (primary) contentOnSurface(scheme.accent) else scheme.textPrimary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
