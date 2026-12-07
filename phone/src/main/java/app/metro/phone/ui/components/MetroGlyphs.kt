package app.metro.phone.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import app.metro.phone.data.WeatherCondition
import app.metro.phone.model.QuickActionType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class MetroGlyph {
    ARROW_RIGHT,
    SEARCH,
    CLOSE,
    RESIZE,
    PIN,
    CUSTOMIZE,
    ADD,
    PEOPLE,
    PHOTOS,
    MUSIC,
    PLAY,
    PAUSE,
    PREV,
    NEXT,
    CALENDAR,
    CLOCK,
    SETTINGS,
    WIFI,
    BLUETOOTH,
    TORCH_ON,
    TORCH_OFF,
    BRIGHTNESS,
    NOTIFICATIONS,
    RINGER,
    ASSISTANT,
    SCREEN_TIME,
    FOLDER,
    WIDGET,
    UNDO,
    GAMEPAD,
    PHONE,
    PULSE,
}

@Composable
fun MetroGlyphIcon(
    glyph: MetroGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val s = minOf(w, h)
        val stroke = Stroke(width = (s * 0.085f).coerceAtLeast(1.8f), cap = StrokeCap.Square, join = StrokeJoin.Miter)
        val thinStroke = Stroke(width = (s * 0.065f).coerceAtLeast(1.4f), cap = StrokeCap.Square, join = StrokeJoin.Miter)

        when (glyph) {
            MetroGlyph.ARROW_RIGHT -> {
                val y = h * 0.5f
                drawLine(tint, Offset(w * 0.22f, y), Offset(w * 0.76f, y), strokeWidth = stroke.width)
                val head = Path().apply {
                    moveTo(w * 0.52f, h * 0.25f)
                    lineTo(w * 0.78f, y)
                    lineTo(w * 0.52f, h * 0.75f)
                }
                drawPath(head, tint, style = stroke)
            }
            MetroGlyph.SEARCH -> {
                val r = s * 0.25f
                val cx = w * 0.43f
                val cy = h * 0.43f
                drawCircle(tint, radius = r, center = Offset(cx, cy), style = stroke)
                drawLine(tint, Offset(cx + r * 0.72f, cy + r * 0.72f), Offset(w * 0.82f, h * 0.82f), strokeWidth = stroke.width)
            }
            MetroGlyph.CLOSE -> {
                drawLine(tint, Offset(w * 0.26f, h * 0.26f), Offset(w * 0.74f, h * 0.74f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.74f, h * 0.26f), Offset(w * 0.26f, h * 0.74f), strokeWidth = stroke.width)
            }
            MetroGlyph.RESIZE -> {
                // WP 8.1 diagonal resize arrow pointing bottom-right / top-left
                drawLine(tint, Offset(w * 0.26f, h * 0.74f), Offset(w * 0.74f, h * 0.26f), strokeWidth = stroke.width)
                val p1 = Path().apply {
                    moveTo(w * 0.48f, h * 0.26f)
                    lineTo(w * 0.74f, h * 0.26f)
                    lineTo(w * 0.74f, h * 0.52f)
                }
                val p2 = Path().apply {
                    moveTo(w * 0.52f, h * 0.74f)
                    lineTo(w * 0.26f, h * 0.74f)
                    lineTo(w * 0.26f, h * 0.48f)
                }
                drawPath(p1, tint, style = thinStroke)
                drawPath(p2, tint, style = thinStroke)
            }
            MetroGlyph.PIN -> {
                drawRect(tint, topLeft = Offset(w * 0.32f, h * 0.22f), size = Size(w * 0.36f, h * 0.34f), style = stroke)
                drawLine(tint, Offset(w * 0.24f, h * 0.56f), Offset(w * 0.76f, h * 0.56f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.5f, h * 0.56f), Offset(w * 0.5f, h * 0.84f), strokeWidth = stroke.width)
            }
            MetroGlyph.CUSTOMIZE -> {
                val r = s * 0.08f
                drawCircle(tint, r, Offset(w * 0.26f, h * 0.5f))
                drawCircle(tint, r, Offset(w * 0.50f, h * 0.5f))
                drawCircle(tint, r, Offset(w * 0.74f, h * 0.5f))
            }
            MetroGlyph.ADD -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.22f), Offset(w * 0.5f, h * 0.78f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.22f, h * 0.5f), Offset(w * 0.78f, h * 0.5f), strokeWidth = stroke.width)
            }
            MetroGlyph.PEOPLE -> {
                drawCircle(tint, s * 0.14f, Offset(w * 0.38f, h * 0.34f), style = stroke)
                drawArc(tint, 180f, 180f, false, Offset(w * 0.16f, h * 0.52f), Size(w * 0.44f, h * 0.36f), style = stroke)
                drawCircle(tint, s * 0.11f, Offset(w * 0.68f, h * 0.38f), style = thinStroke)
                drawArc(tint, 200f, 160f, false, Offset(w * 0.52f, h * 0.56f), Size(w * 0.34f, h * 0.28f), style = thinStroke)
            }
            MetroGlyph.PHOTOS -> {
                drawRect(tint, Offset(w * 0.16f, h * 0.22f), Size(w * 0.68f, h * 0.56f), style = stroke)
                drawCircle(tint, s * 0.07f, Offset(w * 0.34f, h * 0.38f))
                val mtn = Path().apply {
                    moveTo(w * 0.20f, h * 0.74f)
                    lineTo(w * 0.44f, h * 0.48f)
                    lineTo(w * 0.60f, h * 0.64f)
                    lineTo(w * 0.70f, h * 0.54f)
                    lineTo(w * 0.82f, h * 0.74f)
                }
                drawPath(mtn, tint, style = thinStroke)
            }
            MetroGlyph.MUSIC -> {
                drawLine(tint, Offset(w * 0.40f, h * 0.70f), Offset(w * 0.40f, h * 0.24f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.74f, h * 0.64f), Offset(w * 0.74f, h * 0.18f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.40f, h * 0.24f), Offset(w * 0.74f, h * 0.18f), strokeWidth = stroke.width * 1.3f)
                drawCircle(tint, s * 0.11f, Offset(w * 0.32f, h * 0.70f))
                drawCircle(tint, s * 0.11f, Offset(w * 0.66f, h * 0.64f))
            }
            MetroGlyph.PLAY -> {
                val p = Path().apply {
                    moveTo(w * 0.32f, h * 0.24f)
                    lineTo(w * 0.76f, h * 0.50f)
                    lineTo(w * 0.32f, h * 0.76f)
                    close()
                }
                drawPath(p, tint)
            }
            MetroGlyph.PAUSE -> {
                drawRect(tint, Offset(w * 0.28f, h * 0.24f), Size(w * 0.14f, h * 0.52f))
                drawRect(tint, Offset(w * 0.58f, h * 0.24f), Size(w * 0.14f, h * 0.52f))
            }
            MetroGlyph.NEXT -> {
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.26f)
                    lineTo(w * 0.64f, h * 0.50f)
                    lineTo(w * 0.24f, h * 0.74f)
                    close()
                }
                drawPath(p, tint)
                drawRect(tint, Offset(w * 0.68f, h * 0.26f), Size(w * 0.09f, h * 0.48f))
            }
            MetroGlyph.CALENDAR -> {
                drawRect(tint, Offset(w * 0.18f, h * 0.24f), Size(w * 0.64f, h * 0.58f), style = stroke)
                drawLine(tint, Offset(w * 0.18f, h * 0.38f), Offset(w * 0.82f, h * 0.38f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.34f, h * 0.16f), Offset(w * 0.34f, h * 0.30f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.66f, h * 0.16f), Offset(w * 0.66f, h * 0.30f), strokeWidth = stroke.width)
            }
            MetroGlyph.CLOCK -> {
                drawCircle(tint, s * 0.34f, Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.28f), strokeWidth = stroke.width)
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.68f, h * 0.56f), strokeWidth = stroke.width)
            }
            MetroGlyph.SETTINGS -> {
                val cx = w * 0.5f
                val cy = h * 0.5f
                drawCircle(tint, s * 0.17f, Offset(cx, cy), style = stroke)
                for (i in 0 until 8) {
                    val a = i * (PI / 4.0)
                    val r0 = s * 0.24f
                    val r1 = s * 0.36f
                    drawLine(
                        tint,
                        Offset(cx + (cos(a) * r0).toFloat(), cy + (sin(a) * r0).toFloat()),
                        Offset(cx + (cos(a) * r1).toFloat(), cy + (sin(a) * r1).toFloat()),
                        strokeWidth = stroke.width,
                    )
                }
            }
            MetroGlyph.WIFI -> {
                val cx = w * 0.5f
                val by = h * 0.74f
                drawCircle(tint, s * 0.06f, Offset(cx, by))
                drawArc(tint, 225f, 90f, false, Offset(cx - s * 0.20f, by - s * 0.20f), Size(s * 0.40f, s * 0.40f), style = stroke)
                drawArc(tint, 225f, 90f, false, Offset(cx - s * 0.36f, by - s * 0.36f), Size(s * 0.72f, s * 0.72f), style = stroke)
            }
            MetroGlyph.BLUETOOTH -> {
                val p = Path().apply {
                    moveTo(w * 0.34f, h * 0.32f)
                    lineTo(w * 0.66f, h * 0.66f)
                    lineTo(w * 0.50f, h * 0.82f)
                    lineTo(w * 0.50f, h * 0.18f)
                    lineTo(w * 0.66f, h * 0.34f)
                    lineTo(w * 0.34f, h * 0.68f)
                }
                drawPath(p, tint, style = thinStroke)
            }
            MetroGlyph.TORCH_ON, MetroGlyph.TORCH_OFF -> {
                val p = Path().apply {
                    moveTo(w * 0.34f, h * 0.26f)
                    lineTo(w * 0.66f, h * 0.26f)
                    lineTo(w * 0.58f, h * 0.46f)
                    lineTo(w * 0.58f, h * 0.80f)
                    lineTo(w * 0.42f, h * 0.80f)
                    lineTo(w * 0.42f, h * 0.46f)
                    close()
                }
                if (glyph == MetroGlyph.TORCH_ON) {
                    drawPath(p, tint)
                    drawLine(tint, Offset(w * 0.5f, h * 0.08f), Offset(w * 0.5f, h * 0.18f), strokeWidth = thinStroke.width)
                    drawLine(tint, Offset(w * 0.28f, h * 0.12f), Offset(w * 0.35f, h * 0.20f), strokeWidth = thinStroke.width)
                    drawLine(tint, Offset(w * 0.72f, h * 0.12f), Offset(w * 0.65f, h * 0.20f), strokeWidth = thinStroke.width)
                } else {
                    drawPath(p, tint, style = stroke)
                }
            }
            MetroGlyph.BRIGHTNESS -> {
                val cx = w * 0.5f
                val cy = h * 0.5f
                drawCircle(tint, s * 0.18f, Offset(cx, cy), style = stroke)
                for (i in 0 until 8) {
                    val a = i * (PI / 4.0)
                    drawLine(
                        tint,
                        Offset(cx + (cos(a) * s * 0.26f).toFloat(), cy + (sin(a) * s * 0.26f).toFloat()),
                        Offset(cx + (cos(a) * s * 0.37f).toFloat(), cy + (sin(a) * s * 0.37f).toFloat()),
                        strokeWidth = thinStroke.width,
                    )
                }
            }
            MetroGlyph.NOTIFICATIONS -> {
                drawRect(tint, Offset(w * 0.18f, h * 0.22f), Size(w * 0.64f, h * 0.44f), style = stroke)
                val tail = Path().apply {
                    moveTo(w * 0.34f, h * 0.66f)
                    lineTo(w * 0.34f, h * 0.82f)
                    lineTo(w * 0.52f, h * 0.66f)
                }
                drawPath(tail, tint, style = stroke)
            }
            MetroGlyph.RINGER -> {
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.40f)
                    lineTo(w * 0.40f, h * 0.40f)
                    lineTo(w * 0.60f, h * 0.22f)
                    lineTo(w * 0.60f, h * 0.78f)
                    lineTo(w * 0.40f, h * 0.60f)
                    lineTo(w * 0.24f, h * 0.60f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawArc(tint, -45f, 90f, false, Offset(w * 0.52f, h * 0.30f), Size(w * 0.28f, h * 0.40f), style = thinStroke)
            }
            MetroGlyph.ASSISTANT -> {
                // Four-point Metro star / voice spark
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.14f)
                    lineTo(w * 0.60f, h * 0.40f)
                    lineTo(w * 0.86f, h * 0.50f)
                    lineTo(w * 0.60f, h * 0.60f)
                    lineTo(w * 0.50f, h * 0.86f)
                    lineTo(w * 0.40f, h * 0.60f)
                    lineTo(w * 0.14f, h * 0.50f)
                    lineTo(w * 0.40f, h * 0.40f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            MetroGlyph.SCREEN_TIME -> {
                drawRect(tint, Offset(w * 0.24f, h * 0.16f), Size(w * 0.52f, h * 0.68f), style = stroke)
                drawRect(tint, Offset(w * 0.34f, h * 0.44f), Size(w * 0.08f, h * 0.26f))
                drawRect(tint, Offset(w * 0.47f, h * 0.32f), Size(w * 0.08f, h * 0.38f))
                drawRect(tint, Offset(w * 0.60f, h * 0.52f), Size(w * 0.08f, h * 0.18f))
            }
            MetroGlyph.FOLDER -> {
                val p = Path().apply {
                    moveTo(w * 0.16f, h * 0.26f)
                    lineTo(w * 0.42f, h * 0.26f)
                    lineTo(w * 0.50f, h * 0.34f)
                    lineTo(w * 0.84f, h * 0.34f)
                    lineTo(w * 0.84f, h * 0.76f)
                    lineTo(w * 0.16f, h * 0.76f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            MetroGlyph.WIDGET -> {
                drawRect(tint, Offset(w * 0.18f, h * 0.18f), Size(w * 0.28f, h * 0.28f), style = stroke)
                drawRect(tint, Offset(w * 0.54f, h * 0.18f), Size(w * 0.28f, h * 0.28f), style = stroke)
                drawRect(tint, Offset(w * 0.18f, h * 0.54f), Size(w * 0.64f, h * 0.28f), style = stroke)
            }
            MetroGlyph.UNDO -> {
                drawArc(
                    color = tint,
                    startAngle = 210f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(w * 0.20f, h * 0.22f),
                    size = Size(w * 0.60f, h * 0.56f),
                    style = stroke,
                )
                val head = Path().apply {
                    moveTo(w * 0.18f, h * 0.22f)
                    lineTo(w * 0.18f, h * 0.44f)
                    lineTo(w * 0.40f, h * 0.44f)
                }
                drawPath(head, tint, style = stroke)
            }
            MetroGlyph.GAMEPAD -> {
                // Crisp Metro handheld controller silhouette
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.28f),
                    size = Size(w * 0.72f, h * 0.44f),
                    cornerRadius = CornerRadius(s * 0.18f, s * 0.18f),
                    style = stroke,
                )
                // Left D-pad
                drawLine(tint, Offset(w * 0.28f, h * 0.50f), Offset(w * 0.42f, h * 0.50f), strokeWidth = thinStroke.width)
                drawLine(tint, Offset(w * 0.35f, h * 0.43f), Offset(w * 0.35f, h * 0.57f), strokeWidth = thinStroke.width)
                // Right ABXY dots
                drawCircle(tint, s * 0.04f, Offset(w * 0.65f, h * 0.44f))
                drawCircle(tint, s * 0.04f, Offset(w * 0.71f, h * 0.50f))
                drawCircle(tint, s * 0.04f, Offset(w * 0.65f, h * 0.56f))
                drawCircle(tint, s * 0.04f, Offset(w * 0.59f, h * 0.50f))
            }
            MetroGlyph.PHONE -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.28f, h * 0.14f),
                    size = Size(w * 0.44f, h * 0.72f),
                    cornerRadius = CornerRadius(s * 0.06f, s * 0.06f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.42f, h * 0.74f), Offset(w * 0.58f, h * 0.74f), strokeWidth = thinStroke.width)
            }
            MetroGlyph.PREV -> {
                drawLine(tint, Offset(w * 0.28f, h * 0.26f), Offset(w * 0.28f, h * 0.74f), strokeWidth = stroke.width)
                val tri = Path().apply {
                    moveTo(w * 0.74f, h * 0.26f)
                    lineTo(w * 0.36f, h * 0.5f)
                    lineTo(w * 0.74f, h * 0.74f)
                    close()
                }
                drawPath(tri, tint)
            }
            MetroGlyph.PULSE -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.54f)
                    lineTo(w * 0.32f, h * 0.54f)
                    lineTo(w * 0.43f, h * 0.24f)
                    lineTo(w * 0.57f, h * 0.76f)
                    lineTo(w * 0.68f, h * 0.54f)
                    lineTo(w * 0.86f, h * 0.54f)
                }
                drawPath(p, tint, style = stroke)
            }
        }
    }
}

fun QuickActionType.glyph(torchOn: Boolean = false): MetroGlyph = when (this) {
    QuickActionType.WIFI -> MetroGlyph.WIFI
    QuickActionType.BLUETOOTH -> MetroGlyph.BLUETOOTH
    QuickActionType.TORCH -> if (torchOn) MetroGlyph.TORCH_ON else MetroGlyph.TORCH_OFF
    QuickActionType.RINGER -> MetroGlyph.RINGER
    QuickActionType.AI_ASSISTANT -> MetroGlyph.ASSISTANT
    QuickActionType.BRIGHTNESS -> MetroGlyph.BRIGHTNESS
    QuickActionType.NOTIFICATIONS -> MetroGlyph.NOTIFICATIONS
    QuickActionType.SETTINGS -> MetroGlyph.SETTINGS
}

@Composable
fun WeatherConditionIcon(
    condition: WeatherCondition,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        drawWeather(condition, tint)
    }
}

private fun DrawScope.drawWeather(condition: WeatherCondition, tint: Color) {
    val w = size.width
    val h = size.height
    val s = minOf(w, h)
    val stroke = Stroke(width = (s * 0.075f).coerceAtLeast(1.8f), cap = StrokeCap.Square)

    fun drawCloud(offsetY: Float = 0f, scale: Float = 1f) {
        val top = h * 0.36f + offsetY
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.20f, top + s * 0.10f * scale),
            size = Size(w * 0.60f * scale, h * 0.26f * scale),
            cornerRadius = CornerRadius(s * 0.13f, s * 0.13f),
            style = stroke,
        )
        drawArc(
            color = tint,
            startAngle = 195f,
            sweepAngle = 165f,
            useCenter = false,
            topLeft = Offset(w * 0.32f, top - s * 0.06f * scale),
            size = Size(w * 0.34f * scale, h * 0.30f * scale),
            style = stroke,
        )
    }

    when (condition) {
        WeatherCondition.CLEAR -> {
            val cx = w * 0.5f
            val cy = h * 0.5f
            drawCircle(tint, s * 0.20f, Offset(cx, cy), style = stroke)
            for (i in 0 until 8) {
                val a = i * (PI / 4.0)
                drawLine(
                    tint,
                    Offset(cx + (cos(a) * s * 0.28f).toFloat(), cy + (sin(a) * s * 0.28f).toFloat()),
                    Offset(cx + (cos(a) * s * 0.39f).toFloat(), cy + (sin(a) * s * 0.39f).toFloat()),
                    strokeWidth = stroke.width,
                )
            }
        }
        WeatherCondition.PARTLY_CLOUDY -> {
            drawCircle(tint, s * 0.14f, Offset(w * 0.66f, h * 0.32f), style = stroke)
            drawCloud(offsetY = s * 0.08f, scale = 0.92f)
        }
        WeatherCondition.CLOUDY -> drawCloud()
        WeatherCondition.FOG -> {
            drawLine(tint, Offset(w * 0.18f, h * 0.34f), Offset(w * 0.82f, h * 0.34f), strokeWidth = stroke.width)
            drawLine(tint, Offset(w * 0.24f, h * 0.50f), Offset(w * 0.76f, h * 0.50f), strokeWidth = stroke.width)
            drawLine(tint, Offset(w * 0.18f, h * 0.66f), Offset(w * 0.82f, h * 0.66f), strokeWidth = stroke.width)
        }
        WeatherCondition.RAIN -> {
            drawCloud(offsetY = -s * 0.06f)
            drawLine(tint, Offset(w * 0.34f, h * 0.70f), Offset(w * 0.28f, h * 0.86f), strokeWidth = stroke.width)
            drawLine(tint, Offset(w * 0.52f, h * 0.70f), Offset(w * 0.46f, h * 0.86f), strokeWidth = stroke.width)
            drawLine(tint, Offset(w * 0.70f, h * 0.70f), Offset(w * 0.64f, h * 0.86f), strokeWidth = stroke.width)
        }
        WeatherCondition.SNOW -> {
            drawCloud(offsetY = -s * 0.06f)
            drawCircle(tint, s * 0.045f, Offset(w * 0.34f, h * 0.78f))
            drawCircle(tint, s * 0.045f, Offset(w * 0.52f, h * 0.82f))
            drawCircle(tint, s * 0.045f, Offset(w * 0.70f, h * 0.78f))
        }
        WeatherCondition.STORM -> {
            drawCloud(offsetY = -s * 0.08f)
            val bolt = Path().apply {
                moveTo(w * 0.54f, h * 0.62f)
                lineTo(w * 0.42f, h * 0.78f)
                lineTo(w * 0.54f, h * 0.78f)
                lineTo(w * 0.46f, h * 0.92f)
            }
            drawPath(bolt, tint, style = stroke)
        }
    }
}
