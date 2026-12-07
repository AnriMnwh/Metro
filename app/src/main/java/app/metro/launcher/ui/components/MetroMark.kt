package app.metro.launcher.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.metro.launcher.system.LauncherIcon
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.Metro

/**
 * Metro's own mark (an original design): "Split-Hinge Live Grid" — Phone Start tiles on the left (two neutral mini
 * squares over two stepped accent Live Tiles) divided by a deliberate central hinge from a focused Console Hero tile
 * (`>`) inside a sole pure-white focus frame and bottom quick bar.
 *
 * Uses the exact `108`-unit launcher icon geometry cropped tightly to a `49`-unit viewport centred on `(53.45, 54)`
 * so the 60 dp top-right mark carries no adaptive-icon bleed. Decorative and not focusable; the caller places it
 * centred on `(1791, 90)`.
 */
@Composable
fun MetroMark(modifier: Modifier = Modifier) {
    val accent = LocalAccent.current
    val palette = LauncherIcon.paletteFor(accent)
    val chevInk = LauncherIcon.chevronInkFor(palette.heroColor)
    Canvas(modifier.size(Metro.Dimens.MarkDiameter)) {
        val k = size.minDimension / VIEWPORT
        val c = center
        fun pt(x: Float, y: Float) = c + Offset((x - ORIGIN_X) * k, (y - ORIGIN_Y) * k)
        fun DrawScope.rect(x: Float, y: Float, w: Float, h: Float, color: Color) =
            drawRect(color, pt(x, y), Size(w * k, h * k))

        // Structural neutral tiles (top-left Start pair + bottom-right Console bar)
        rect(31.85f, 32.4f, 7.9f, 7.9f, palette.neutralTileColor)
        rect(41.95f, 32.4f, 7.9f, 7.9f, palette.neutralTileColor)
        rect(53.25f, 66.8f, 21.8f, 8.8f, palette.neutralTileColor)

        // Left-column Phone Start Live Tiles (Tier-2 + Tier-3 accent staircase)
        rect(31.85f, 42.5f, 18.0f, 16.9f, palette.tier2Color)
        rect(31.85f, 61.6f, 18.0f, 14.0f, palette.tier3Color)

        // Right-column focused Console Hero tile (Tier-1 accent) + optically centered chevron
        rect(56.65f, 35.8f, 15.0f, 25.4f, palette.heroColor)
        val chevron = Path().apply {
            val p0 = pt(CHEV_RIGHT[0], CHEV_RIGHT[1])
            moveTo(p0.x, p0.y)
            var i = 2
            while (i < CHEV_RIGHT.size) {
                val p = pt(CHEV_RIGHT[i], CHEV_RIGHT[i + 1])
                lineTo(p.x, p.y)
                i += 2
            }
            close()
        }
        drawPath(chevron, chevInk)

        // Sole pure-white Metro focus frame around the right hero pane
        val frame = Path().apply {
            fillType = PathFillType.EvenOdd
            val o0 = pt(53.25f, 32.4f)
            val o1 = pt(75.05f, 64.6f)
            moveTo(o0.x, o0.y)
            lineTo(o1.x, o0.y)
            lineTo(o1.x, o1.y)
            lineTo(o0.x, o1.y)
            close()
            val i0 = pt(54.95f, 34.1f)
            val i1 = pt(73.35f, 62.9f)
            moveTo(i0.x, i0.y)
            lineTo(i1.x, i0.y)
            lineTo(i1.x, i1.y)
            lineTo(i0.x, i1.y)
            close()
        }
        drawPath(frame, Metro.Colors.TextPrimary)
    }
}

private const val VIEWPORT = 49f
private const val ORIGIN_X = 53.45f
private const val ORIGIN_Y = 54f

// Exact optically centered 90-degree chevron polygon matching ic_launcher_foreground.xml.
private val CHEV_RIGHT = floatArrayOf(63.02f, 43.5f, 68.02f, 48.5f, 63.02f, 53.5f, 61.5f, 51.98f, 64.98f, 48.5f, 61.5f, 45.02f)
