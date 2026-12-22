package app.metro.launcher.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn Metro line glyphs on a 24-unit grid: white 1.6 strokes, round caps. Tint with
 * `ColorFilter.tint(...)`; size with the modifier (rows use 40, tiles 64).
 */
object MetroIcons {
    val Settings: ImageVector by lazy {
        icon("Settings") {
            // Eight teeth: one tooth outline rotated around the centre.
            repeat(8) { i ->
                group(rotate = i * 45f, pivotX = 12f, pivotY = 12f) {
                    line("M10.7 5.5L11 3.2h2l0.3 2.3")
                }
            }
            line(circle(12f, 12f, 6.6f))
            line(circle(12f, 12f, 2.6f))
        }
    }
    val Grid: ImageVector by lazy {
        icon("Grid") { line("M4.5 4.5h3v3h-3z M10.5 4.5h3v3h-3z M16.5 4.5h3v3h-3z M4.5 10.5h3v3h-3z M10.5 10.5h3v3h-3z M16.5 10.5h3v3h-3z M4.5 16.5h3v3h-3z M10.5 16.5h3v3h-3z M16.5 16.5h3v3h-3z") }
    }
    val Pin: ImageVector by lazy {
        icon("Pin") { line("M8.5 3h7 M9.5 3v6.5L6.5 14h11l-3-4.5V3 M12 14v7") }
    }
    val Unpin: ImageVector by lazy {
        icon("Unpin") { line("M8.5 3h7 M9.5 3v6.5L6.5 14h11l-3-4.5V3 M12 14v7 M3.5 3.5l17 17") }
    }
    val Front: ImageVector by lazy {
        // Arrow into the top-right corner (Move to front puts the pin top-right).
        icon("Front") { line("M4 20L18 6 M9 5h10v10 M4 4h4 M20 20v-4") }
    }
    val Info: ImageVector by lazy {
        icon("Info") { line(circle(12f, 12f, 9f) + " M12 11v6 M12 7.6v0.2") }
    }
    val Trash: ImageVector by lazy {
        icon("Trash") { line("M4 7h16 M9.5 7V4h5v3 M6 7l1 13h10l1-13 M10 10.5v6 M14 10.5v6") }
    }
    val Sun: ImageVector by lazy {
        icon("Sun") {
            line(circle(12f, 12f, 4f))
            repeat(8) { i -> group(rotate = i * 45f, pivotX = 12f, pivotY = 12f) { line("M12 2.5v2.5") } }
        }
    }
    val Volume: ImageVector by lazy {
        icon("Volume") { line("M3.5 9h4l5-4.5v15l-5-4.5h-4z M16 9a4.2 4.2 0 0 1 0 6 M18.6 6.4a8 8 0 0 1 0 11.2") }
    }
    val Gauge: ImageVector by lazy {
        icon("Gauge") { line("M3.5 17a8.5 8.5 0 0 1 17 0 M12 17l4.2-5.6 M3.5 17h17 M6.2 10.6l1.2 1 M12 8.5v1.5 M17.8 10.6l-1.2 1") }
    }
    val Wifi: ImageVector by lazy {
        icon("Wifi") { line("M2.5 9a13.5 13.5 0 0 1 19 0 M5.5 12.5a9.2 9.2 0 0 1 13 0 M8.5 16a4.9 4.9 0 0 1 7 0 M12 19.5v0.2") }
    }
    val Bluetooth: ImageVector by lazy {
        icon("Bluetooth") { line("M6.5 7.5l11 9-5.5 4.5V3l5.5 4.5-11 9") }
    }
    val Bell: ImageVector by lazy {
        icon("Bell") { line("M4.5 17h15l-1.8-2.5V10.5a5.7 5.7 0 0 0-11.4 0v4z M10 20.5h4") }
    }
    val Store: ImageVector by lazy {
        icon("Store") { line("M4 8h16l-1.2 13H5.2z M8.8 8V6.2a3.2 3.2 0 0 1 6.4 0V8") }
    }
    val Gamepad: ImageVector by lazy {
        icon("Gamepad") {
            line(
                "M7 7.5h10a4 4 0 0 1 3.9 3.2l1 5.4a2.1 2.1 0 0 1-3.6 1.8L16 15.5H8l-2.3 2.4a2.1 2.1 0 0 1-3.6-1.8l1-5.4A4 4 0 0 1 7 7.5z" +
                    " M7.5 10v3.5 M5.75 11.75h3.5 M15.5 11v0.2 M17.5 12.8v0.2",
            )
        }
    }
    val Film: ImageVector by lazy {
        icon("Film") { line("M3 5h18v14H3z M7 5v14 M17 5v14 M3 9.5h4 M3 14.5h4 M17 9.5h4 M17 14.5h4") }
    }
    val Music: ImageVector by lazy {
        icon("Music") { line("M9 18V5.5l11-2.5v13" + circle(6f, 18f, 3f) + circle(17f, 16f, 3f)) }
    }
    val Gift: ImageVector by lazy {
        icon("Gift") {
            line("M3.5 8h17v4h-17z M5 12v8.5h14V12 M12 8v12.5 M12 8C11 4.5 6.5 3.8 7.2 6.6 7.6 8 12 8 12 8 M12 8c1-3.5 5.5-4.2 4.8-1.4C16.4 8 12 8 12 8")
        }
    }
    val Palette: ImageVector by lazy {
        icon("Palette") {
            line(
                "M12 3a9 9 0 0 0 0 18c1.4 0 2-0.9 2-1.9 0-1.2-1-1.5-1-2.6 0-1 0.8-1.5 1.8-1.5H17a4 4 0 0 0 4-4C21 6.6 17 3 12 3z" +
                    " M7.5 11.5v0.2 M9.8 7.6v0.2 M14.2 7.6v0.2 M17 11v0.2",
            )
        }
    }
    val Eye: ImageVector by lazy {
        icon("Eye") { line(EYE + circle(12f, 12f, 3f)) }
    }
    val EyeOff: ImageVector by lazy {
        icon("EyeOff") { line(EYE + circle(12f, 12f, 3f) + " M3.5 3.5l17 17") }
    }
    val Image: ImageVector by lazy {
        icon("Image") { line("M3 5h18v14H3z M3 16l5-5 4.5 4.5 3-3L21 18 M15.5 8.5v0.2") }
    }
    val Home: ImageVector by lazy {
        icon("Home") { line("M3 11.5l9-8 9 8 M5.5 9.5V21h4.5v-6h4v6h4.5V9.5") }
    }
    val Play: ImageVector by lazy {
        icon("Play") { line("M7 4.5l12.5 7.5L7 19.5z") }
    }
    val Pause: ImageVector by lazy {
        icon("Pause") { line("M8 4.5v15 M16 4.5v15") }
    }
    val Previous: ImageVector by lazy {
        icon("Previous") { line("M5.5 4.5v15 M19 4.5L8.5 12 19 19.5z") }
    }
    val Next: ImageVector by lazy {
        icon("Next") { line("M18.5 4.5v15 M5 4.5L15.5 12 5 19.5z") }
    }
    val Search: ImageVector by lazy {
        icon("Search") { line(circle(10f, 10f, 6.5f) + " M14.8 14.8l5.7 5.7") }
    }
    val Profile: ImageVector by lazy {
        icon("Profile") { line(circle(12f, 8f, 4.2f) + " M3.5 21a8.5 8.5 0 0 1 17 0") }
    }
    val Toggle: ImageVector by lazy {
        icon("Toggle") { line("M8 6.5h8a5.5 5.5 0 0 1 0 11H8a5.5 5.5 0 0 1 0-11z" + circle(16f, 12f, 3f)) }
    }
    val More: ImageVector by lazy {
        icon("More") { line("M5.5 12v0.2 M12 12v0.2 M18.5 12v0.2") }
    }
    val Refresh: ImageVector by lazy {
        icon("Refresh") { line("M19.5 12a7.5 7.5 0 1 1-2.2-5.3 M19.5 4v4.5H15") }
    }
    val Globe: ImageVector by lazy {
        icon("Globe") { line(circle(12f, 12f, 9f) + " M3 12h18 M12 3c-3.5 3.5-3.5 14.5 0 18 M12 3c3.5 3.5 3.5 14.5 0 18") }
    }
    val Download: ImageVector by lazy {
        icon("Download") { line("M12 4v11 M7.5 10.5L12 15l4.5-4.5 M4.5 19.5h15") }
    }
    val News: ImageVector by lazy {
        icon("News") { line("M4 5h13v14H6a2 2 0 0 1-2-2z M17 9h3v8a2 2 0 0 1-2 2 M7.5 9h6 M7.5 12.5h6 M7.5 16h4") }
    }
    val Phone: ImageVector by lazy {
        icon("Phone") { line("M7.5 2.5h9A1.5 1.5 0 0 1 18 4v16a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 6 20V4a1.5 1.5 0 0 1 1.5-1.5z M10.5 18.5h3") }
    }
    val Snap: ImageVector by lazy {
        icon("Snap") { line("M3.5 5h17v14h-17z M14 5v14 M6.5 9h4 M6.5 12.5h4") }
    }
    val Switcher: ImageVector by lazy {
        icon("Switcher") { line("M6.5 6h11v12h-11z M3 8.5v7 M21 8.5v7") }
    }
    val Back: ImageVector by lazy {
        icon("Back") { line("M19 12H5 M11 6l-6 6 6 6") }
    }
    val Lock: ImageVector by lazy {
        icon("Lock") { line("M6 11h12v9H6z M8.5 11V8a3.5 3.5 0 0 1 7 0v3") }
    }
}

private const val EYE = "M2 12C4.5 7.5 8 5 12 5s7.5 2.5 10 7C19.5 16.5 16 19 12 19S4.5 16.5 2 12z"

/** A closed circle as two arcs, for use inside path strings. */
private fun circle(cx: Float, cy: Float, r: Float) =
    " M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

private inline fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name = "Metro.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply(block)
        .build()

private fun ImageVector.Builder.line(pathData: String) {
    addPath(
        pathData = addPathNodes(pathData),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.6f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
}
