package app.metro.launcher.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.resolveTileContentColor
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalTileTextColor
import app.metro.launcher.ui.theme.Metro

/**
 * An opaque media tile (screenshots, recordings, now playing, feed items): [image] cropped to the tile, with [title]
 * (up to [titleLines] lines) and [subtitle] bottom-left on a dark fade. Without an image the tile is a dim accent fill,
 * so it stays visible on a pure black (OLED) page. With a [strip] the bottom 102 px become a black 60 % band holding
 * the caller's row (play/pause square, title, artist) instead of the caption. A / tap → [onClick]; X → [onX]. The focus
 * frame sits in the gutter, like any tile.
 */
@Composable
fun MediaTile(
    modifier: Modifier,
    image: ImageBitmap?,
    title: String,
    subtitle: String? = null,
    titleLines: Int = 1,
    large: Boolean = false,
    onClick: () -> Unit,
    onX: (() -> Unit)? = null,
    strip: (@Composable RowScope.() -> Unit)? = null,
) {
    val placeholder = artPlaceholder()
    val fill = if (image == null) LocalAccent.current.copy(alpha = EMPTY_ACCENT_ALPHA).compositeOver(placeholder) else placeholder
    val textMode = LocalTileTextColor.current
    val titleColor = resolveTileContentColor(textMode, Metro.Colors.TextPrimary)
    val subColor = if (textMode == TileTextColor.BLACK) Color(0xCC000000) else Metro.Colors.TextSecondary
    val stripBg = if (textMode == TileTextColor.BLACK) CaptionLightBox else Metro.Colors.CaptionBox
    val scrimBrush = if (textMode == TileTextColor.BLACK) CaptionLightScrim else CaptionScrim
    Box(
        modifier
            .then(rememberMetroInput(onClick = onClick, onX = onX))
            .semantics { contentDescription = title }
            .clipToBounds()
            .background(fill),
    ) {
        if (image != null) {
            Image(bitmap = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (strip != null) {
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(Metro.Dimens.NowPlayingStrip)
                    .background(stripBg),
                verticalAlignment = Alignment.CenterVertically,
                content = strip,
            )
        } else {
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(scrimBrush)
                    .padding(
                        start = Metro.Dimens.TileLabelStart,
                        end = Metro.Dimens.TileLabelStart,
                        top = Metro.Dimens.TileLabelBottom,
                        bottom = Metro.Dimens.TileLabelBottom,
                    ),
            ) {
                BasicText(
                    text = title,
                    style = (if (large) Metro.Type.MenuTitle else Metro.Type.TileLabel).copy(color = titleColor),
                    maxLines = titleLines,
                    softWrap = titleLines > 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    BasicText(subtitle, style = Metro.Type.ListSubLine.copy(color = subColor), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val CaptionScrim = Brush.verticalGradient(listOf(Color.Transparent, Metro.Colors.CaptionBox))
private val CaptionLightBox = Color(0xCCFFFFFF)
private val CaptionLightScrim = Brush.verticalGradient(listOf(Color.Transparent, CaptionLightBox))

/** Accent strength of a media tile with no image: visible on black, still clearly a placeholder. */
private const val EMPTY_ACCENT_ALPHA = 0.3f

@Preview(widthDp = 1200, heightDp = 500, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun MediaTilePreview() = PreviewHost {
    Row(Modifier.padding(30.dp), horizontalArrangement = Arrangement.spacedBy(Metro.Dimens.TileGap)) {
        MediaTile(
            Modifier.size(Metro.Dimens.LargeMediaWidth, Metro.Dimens.LargeMediaHeight),
            image = null, title = "Now playing", onClick = {},
        ) {
            Box(Modifier.size(Metro.Dimens.NowPlayingStrip).background(LocalAccent.current))
            Column(Modifier.padding(horizontal = Metro.Dimens.TileLabelStart)) {
                BasicText("Track title", style = Metro.Type.ListTitle)
                BasicText("Artist", style = Metro.Type.ListSubLine)
            }
        }
        MediaTile(
            Modifier.size(Metro.Dimens.MediaSmallWidth, Metro.Dimens.TileUnit),
            image = null, title = "Retro Arch", subtitle = "4h ago", onClick = {},
        )
    }
}
