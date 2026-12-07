package app.metro.launcher.system

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import app.metro.core.ui.MetroPalette

/**
 * Syncs the dynamic `CATEGORY_LAUNCHER` `<activity-alias>` in `AndroidManifest.xml` to match the user's chosen
 * accent across both [MetroPalette.Console] (14 accents), [MetroPalette.StartAccents] (20 Phone Start accents), custom
 * `#RRGGBB` hex colors, and dynamic system accents.
 *
 * Also supplies the approved 3-tier tonal colors for the "Split-Hinge Live Grid" mark shared with `MetroMark`.
 *
 * `MainActivity` itself stays permanently enabled as `CATEGORY_HOME` + `CATEGORY_DEFAULT` so toggling launcher
 * aliases never drops Metro as the default home launcher.
 */
object LauncherIcon {
    private const val TAG = "LauncherIcon"

    val DefaultNeutralTile = Color(0xFF47474B)
    val DarkChevronInk = Color(0xFF101216)

    data class Variant(
        val accentArgb: Int,
        val heroColor: Color,
        val tier2Color: Color,
        val tier3Color: Color,
        val neutralTileColor: Color,
        val aliasClassName: String,
    )

    const val DEFAULT_ALIAS = "app.metro.launcher.LauncherIconNavy"

    /**
     * 20 adaptive icon variants: all 14 [MetroPalette.Console] accents plus 6 signature [MetroPalette.StartAccents] hues
     * (`Cyan`, `Lime`, `Indigo`, `Rose`, `Brown`, `Steel`). Any other swatch, custom hex, or system accent
     * wallpaper accent resolves to its perceptually nearest variant.
     */
    val variants: List<Variant> = listOf(
        // --- 14 Console accents (same order as MetroPalette.Console) ---
        Variant(0xFF107C10.toInt(), Color(0xFF107C10), Color(0xFF106710), Color(0xFF0E520E), DefaultNeutralTile, "app.metro.launcher.LauncherIconGreen"),
        Variant(0xFF498205.toInt(), Color(0xFF498205), Color(0xFF3D6B06), Color(0xFF2F5305), DefaultNeutralTile, "app.metro.launcher.LauncherIconMoss"),
        Variant(0xFF00B294.toInt(), Color(0xFF00B294), Color(0xFF00836E), Color(0xFF005B4E), DefaultNeutralTile, "app.metro.launcher.LauncherIconTeal"),
        Variant(0xFF00B7C3.toInt(), Color(0xFF00B7C3), Color(0xFF008792), Color(0xFF005E68), DefaultNeutralTile, "app.metro.launcher.LauncherIconTurquoise"),
        Variant(0xFF0078D7.toInt(), Color(0xFF0078D7), Color(0xFF055EA8), Color(0xFF08477E), DefaultNeutralTile, "app.metro.launcher.LauncherIconBlue"),
        Variant(0xFF0063B1.toInt(), Color(0xFF0063B1), Color(0xFF065394), Color(0xFF094376), DefaultNeutralTile, DEFAULT_ALIAS),
        Variant(0xFF744DA9.toInt(), Color(0xFF744DA9), Color(0xFF5D3D8A), Color(0xFF462D6B), DefaultNeutralTile, "app.metro.launcher.LauncherIconPurple"),
        Variant(0xFFB4009E.toInt(), Color(0xFFB4009E), Color(0xFF8D077D), Color(0xFF67095C), DefaultNeutralTile, "app.metro.launcher.LauncherIconPlum"),
        Variant(0xFFE3008C.toInt(), Color(0xFFE3008C), Color(0xFFAE086E), Color(0xFF7C0A50), DefaultNeutralTile, "app.metro.launcher.LauncherIconPink"),
        Variant(0xFFE81123.toInt(), Color(0xFFE81123), Color(0xFFB4111F), Color(0xFF84101A), DefaultNeutralTile, "app.metro.launcher.LauncherIconRed"),
        Variant(0xFFDA3B01.toInt(), Color(0xFFDA3B01), Color(0xFFA92C03), Color(0xFF7B1F04), DefaultNeutralTile, "app.metro.launcher.LauncherIconRust"),
        Variant(0xFFFF8C00.toInt(), Color(0xFFF26E00), Color(0xFFBD4C00), Color(0xFF893300), DefaultNeutralTile, "app.metro.launcher.LauncherIconOrange"),
        Variant(0xFFFFB900.toInt(), Color(0xFFFFB900), Color(0xFFC68200), Color(0xFF8D5800), DefaultNeutralTile, "app.metro.launcher.LauncherIconGold"),
        Variant(0xFF5D5A58.toInt(), Color(0xFF7A7774), Color(0xFF5A5755), Color(0xFF413F3E), Color(0xFF2E2E31), "app.metro.launcher.LauncherIconGrey"),
        // --- 6 Phone Start accent expansions ---
        Variant(0xFF1BA1E2.toInt(), Color(0xFF1495D6), Color(0xFF0E70A3), Color(0xFF0B5077), DefaultNeutralTile, "app.metro.launcher.LauncherIconCyan"),
        Variant(0xFFA4C400.toInt(), Color(0xFFA4C400), Color(0xFF779100), Color(0xFF526600), DefaultNeutralTile, "app.metro.launcher.LauncherIconLime"),
        Variant(0xFF6A00FF.toInt(), Color(0xFF6A00FF), Color(0xFF5409C4), Color(0xFF3E0E90), DefaultNeutralTile, "app.metro.launcher.LauncherIconIndigo"),
        Variant(0xFFF472D0.toInt(), Color(0xFFF472D0), Color(0xFFB84B9C), Color(0xFF843270), DefaultNeutralTile, "app.metro.launcher.LauncherIconRose"),
        Variant(0xFF825A2C.toInt(), Color(0xFF8C6232), Color(0xFF6C4B26), Color(0xFF50371D), DefaultNeutralTile, "app.metro.launcher.LauncherIconBrown"),
        Variant(0xFF647687.toInt(), Color(0xFF647687), Color(0xFF4B5B6A), Color(0xFF374451), Color(0xFF2D2F33), "app.metro.launcher.LauncherIconSteel"),
    )

    private val byAccentArgb: Map<Int, Variant> = variants.associateBy { it.accentArgb }

    /**
     * Exact `<activity-alias>` match for [accentArgb], or the perceptually closest variant via redmean weighted-RGB
     * distance (so all 20 Start swatches, custom `#RRGGBB` hexes, and system accents match naturally).
     */
    fun aliasFor(accentArgb: Int): String =
        (byAccentArgb[accentArgb] ?: nearestVariant(accentArgb)).aliasClassName

    /** Returns the 3-tier tonal colors (`hero`, `tier2`, `tier3`) and structural neutral tile color for [accent]. */
    fun paletteFor(accent: Color): Variant {
        val argb = accent.toArgb()
        byAccentArgb[argb]?.let { return it }
        val r = accent.red
        val g = accent.green
        val b = accent.blue
        return Variant(
            accentArgb = argb,
            heroColor = accent.copy(alpha = 1f),
            tier2Color = Color(r * 0.74f, g * 0.74f, b * 0.74f, 1f),
            tier3Color = Color(r * 0.54f, g * 0.54f, b * 0.54f, 1f),
            neutralTileColor = DefaultNeutralTile,
            aliasClassName = nearestVariant(argb).aliasClassName,
        )
    }

    /** WCAG 2.1 non-text graphic contrast (`>= 3.0:1`): crisp white unless contrast drops below `3.0:1`. */
    fun chevronInkFor(hero: Color): Color {
        val whiteContrast = (1.0 + 0.05) / (hero.luminance().toDouble() + 0.05)
        return if (whiteContrast < 3.0) DarkChevronInk else Color.White
    }

    private fun nearestVariant(argb: Int): Variant {
        val r1 = (argb ushr 16) and 0xFF
        val g1 = (argb ushr 8) and 0xFF
        val b1 = argb and 0xFF
        var best = variants.first()
        var bestDist = Double.MAX_VALUE
        for (v in variants) {
            val r2 = (v.accentArgb ushr 16) and 0xFF
            val g2 = (v.accentArgb ushr 8) and 0xFF
            val b2 = v.accentArgb and 0xFF
            val rMean = (r1 + r2) * 0.5
            val dr = (r1 - r2).toDouble()
            val dg = (g1 - g2).toDouble()
            val db = (b1 - b2).toDouble()
            // Redmean perceptual weighted RGB distance squared
            val dist = (2.0 + rMean / 256.0) * dr * dr + 4.0 * dg * dg + (2.0 + (255.0 - rMean) / 256.0) * db * db
            if (dist < bestDist) {
                bestDist = dist
                best = v
            }
        }
        return best
    }

    /**
     * Enables the `<activity-alias>` matching [accentArgb] and disables all others. No-ops when the matching alias is
     * already the sole active launcher entry. Call from `MainActivity.onStop` so colour browsing stays uninterrupted.
     */
    fun sync(context: Context, accentArgb: Int) {
        val pm = context.packageManager
        val pkg = context.packageName
        val target = aliasFor(accentArgb)

        val enabledAliases = variants.map { it.aliasClassName }.filter { alias ->
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, alias))
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && alias == DEFAULT_ALIAS)
        }
        if (enabledAliases.size == 1 && enabledAliases[0] == target) return

        // Enable target first so Metro always keeps a live LAUNCHER entry, then disable the old ones.
        runCatching {
            if (target !in enabledAliases) {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, target),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            for (alias in enabledAliases) {
                if (alias != target) {
                    pm.setComponentEnabledSetting(
                        ComponentName(pkg, alias),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to switch launcher icon alias to $target", err)
        }
    }
}
