package app.metro.core.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import app.metro.core.R
import kotlin.math.exp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile

/** Shared Selawik font family (SIL Open Font License 1.1, metric-compatible with Segoe UI). */
object MetroFonts {
    val SemilightWeight = FontWeight(350)

    val Selawik = FontFamily(
        Font(R.font.selawik_light, FontWeight.Light),
        Font(R.font.selawik_semilight, SemilightWeight),
        Font(R.font.selawik_regular, FontWeight.Normal),
        Font(R.font.selawik_semibold, FontWeight.SemiBold),
        Font(R.font.selawik_bold, FontWeight.Bold),
    )

    const val OFL_LICENSE_ASSET = "licenses/Selawik-OFL.txt"
}

data class AccentSwatch(val id: String, val name: String, val color: Color)

object MetroPalette {
    val DefaultConsoleCobalt = Color(0xFF0063B1)
    val DefaultCyan = Color(0xFF1BA1E2)

    /** Console dashboard 14-accent palette (`:app`). */
    val Console: List<Color> = listOf(
        Color(0xFF107C10), Color(0xFF498205), Color(0xFF00B294), Color(0xFF00B7C3),
        Color(0xFF0078D7), Color(0xFF0063B1), Color(0xFF744DA9), Color(0xFFB4009E),
        Color(0xFFE3008C), Color(0xFFE81123), Color(0xFFDA3B01), Color(0xFFFF8C00),
        Color(0xFFFFB900), Color(0xFF5D5A58),
    )

    /** 20-color Phone Start accent grid (`:phone`). */
    val StartAccents: List<AccentSwatch> = listOf(
        AccentSwatch("lime", "lime", Color(0xFFA4C400)),
        AccentSwatch("green", "green", Color(0xFF60A917)),
        AccentSwatch("emerald", "emerald", Color(0xFF008A00)),
        AccentSwatch("teal", "teal", Color(0xFF00ABA9)),
        AccentSwatch("cyan", "cyan", Color(0xFF1BA1E2)),
        AccentSwatch("cobalt", "cobalt", Color(0xFF0050EF)),
        AccentSwatch("indigo", "indigo", Color(0xFF6A00FF)),
        AccentSwatch("violet", "violet", Color(0xFFAA00FF)),
        AccentSwatch("pink", "pink", Color(0xFFF472D0)),
        AccentSwatch("magenta", "magenta", Color(0xFFD80073)),
        AccentSwatch("crimson", "crimson", Color(0xFFA20025)),
        AccentSwatch("red", "red", Color(0xFFE51400)),
        AccentSwatch("orange", "orange", Color(0xFFFA6800)),
        AccentSwatch("amber", "amber", Color(0xFFF0A30A)),
        AccentSwatch("yellow", "yellow", Color(0xFFE3C800)),
        AccentSwatch("brown", "brown", Color(0xFF825A2C)),
        AccentSwatch("olive", "olive", Color(0xFF6D8764)),
        AccentSwatch("steel", "steel", Color(0xFF647687)),
        AccentSwatch("mauve", "mauve", Color(0xFF76608A)),
        AccentSwatch("taupe", "taupe", Color(0xFF87794E)),
    )
}

/**
 * Exponential easing curves alongside standard cubic-bezier transitions.
 */
object MetroEasings {
    val Standard: Easing = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1f)

    fun exponentialIn(exponent: Double = 5.0): Easing {
        val denom = exp(exponent) - 1.0
        return Easing { t ->
            if (t <= 0f) 0f else if (t >= 1f) 1f else ((exp(exponent * t) - 1.0) / denom).toFloat()
        }
    }

    fun exponentialOut(exponent: Double = 6.0): Easing {
        val easeIn = exponentialIn(exponent)
        return Easing { t -> 1f - easeIn.transform(1f - t) }
    }

    fun exponentialInOut(exponent: Double = 5.0): Easing {
        val easeIn = exponentialIn(exponent)
        val easeOut = exponentialOut(exponent)
        return Easing { t ->
            if (t < 0.5f) 0.5f * easeIn.transform(t * 2f) else 0.5f + 0.5f * easeOut.transform(t * 2f - 1f)
        }
    }

    /** TurnstileForwardOut / SwivelOut acceleration curve (Silverlight Exponent=5 EaseIn). */
    val TurnstileOut: Easing = exponentialIn(5.0)

    /** TurnstileForwardIn / BackwardIn / HubTile Peek landing curve (Silverlight Exponent=6 EaseOut). */
    val TurnstileIn: Easing = exponentialOut(6.0)

    /** Crisp Live Tile slide / Panorama settle curve. */
    val MetroDecelerate: Easing = exponentialOut(4.5)
}

private const val LIGHT_LUMINANCE_THRESHOLD = 0.34f

fun isLightSurface(
    background: Color,
    alpha: Float = 1f,
    backdrop: Color = Color.Black,
): Boolean {
    val effectiveAlpha = (background.alpha * alpha).coerceIn(0f, 1f)
    val composited = background.copy(alpha = effectiveAlpha).compositeOver(backdrop)
    return composited.luminance() > LIGHT_LUMINANCE_THRESHOLD
}

fun contentOnSurface(
    background: Color,
    alpha: Float = 1f,
    lightContent: Color = Color.White,
    darkContent: Color = Color(0xDE000000),
    backdrop: Color = Color.Black,
): Color = if (isLightSurface(background, alpha, backdrop)) darkContent else lightContent

enum class TileTextColor(val label: String) {
    AUTO("Auto"),
    WHITE("White"),
    BLACK("Black"),
}

fun resolveTileContentColor(
    mode: TileTextColor,
    autoColor: Color,
    lightContent: Color = Color.White,
    darkContent: Color = Color.Black,
): Color = when (mode) {
    TileTextColor.AUTO -> autoColor
    TileTextColor.WHITE -> lightContent
    TileTextColor.BLACK -> darkContent
}

/**
 * Runs [block] whenever [Lifecycle] reaches [state], cancels it when the lifecycle drops below, and returns once
 * DESTROYED. Avoids lint's RepeatOnLifecycleWrongUsage false-positive inside Composable LaunchedEffects.
 */
suspend fun Lifecycle.whileAtLeast(state: Lifecycle.State, block: suspend CoroutineScope.() -> Unit) {
    currentStateFlow
        .takeWhile { it != Lifecycle.State.DESTROYED }
        .map { it.isAtLeast(state) }
        .distinctUntilChanged()
        .collectLatest { active -> if (active) coroutineScope(block) }
}
