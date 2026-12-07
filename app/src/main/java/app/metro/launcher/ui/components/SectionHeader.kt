package app.metro.launcher.ui.components

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import app.metro.launcher.ui.theme.Metro

/**
 * A section header ("PINS", "TOP GAMES (LAST 30 DAYS)"): 17 Semibold, caps, +0.1em, 60 % white. Place its top at
 * [Metro.Dimens.SectionHeaderTop] so the cap centre lands on y=252.
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    BasicText(
        text = text.uppercase(),
        style = Metro.Type.SectionHeader,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
