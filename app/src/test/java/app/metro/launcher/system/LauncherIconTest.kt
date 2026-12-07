package app.metro.launcher.system

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import app.metro.core.ui.MetroPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherIconTest {

    @Test
    fun consolePaletteHasExactOneToOneAliasesAndAllVariantsAreUnique() {
        assertEquals(20, LauncherIcon.variants.size)
        val uniqueAliases = LauncherIcon.variants.map { it.aliasClassName }.toSet()
        assertEquals(LauncherIcon.variants.size, uniqueAliases.size)

        val variantArgbs = LauncherIcon.variants.map { it.accentArgb }.toSet()
        for (consoleColor in MetroPalette.Console) {
            assertTrue(
                "Missing exact launcher icon variant for Console accent $consoleColor",
                consoleColor.toArgb() in variantArgbs,
            )
        }
    }

    @Test
    fun defaultAccentsMapToExactExpectedAliases() {
        assertEquals(
            LauncherIcon.DEFAULT_ALIAS,
            LauncherIcon.aliasFor(MetroPalette.DefaultConsoleCobalt.toArgb()),
        )
        assertEquals(
            "app.metro.launcher.LauncherIconCyan",
            LauncherIcon.aliasFor(MetroPalette.DefaultCyan.toArgb()),
        )
    }

    @Test
    fun startAccentSwatchesResolvePerceptually() {
        val byId = MetroPalette.StartAccents.associateBy { it.id }
        assertEquals("app.metro.launcher.LauncherIconCyan", LauncherIcon.aliasFor(byId.getValue("cyan").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconLime", LauncherIcon.aliasFor(byId.getValue("lime").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconIndigo", LauncherIcon.aliasFor(byId.getValue("indigo").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconRose", LauncherIcon.aliasFor(byId.getValue("pink").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconBrown", LauncherIcon.aliasFor(byId.getValue("brown").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconSteel", LauncherIcon.aliasFor(byId.getValue("steel").color.toArgb()))
        // Non-exact swatches should match their perceptually closest hue rather than always defaulting to Navy.
        assertEquals("app.metro.launcher.LauncherIconRed", LauncherIcon.aliasFor(byId.getValue("red").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconGreen", LauncherIcon.aliasFor(byId.getValue("emerald").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconOrange", LauncherIcon.aliasFor(byId.getValue("orange").color.toArgb()))
        assertEquals("app.metro.launcher.LauncherIconTeal", LauncherIcon.aliasFor(byId.getValue("teal").color.toArgb()))
    }

    @Test
    fun everyVariantHasStrictThreeTierLuminanceAndWcagNonTextChevronContrast() {
        for (v in LauncherIcon.variants) {
            assertTrue(
                "Expected hero > tier2 luminance for ${v.aliasClassName}",
                v.heroColor.luminance() > v.tier2Color.luminance(),
            )
            assertTrue(
                "Expected tier2 > tier3 luminance for ${v.aliasClassName}",
                v.tier2Color.luminance() > v.tier3Color.luminance(),
            )
            val ink = LauncherIcon.chevronInkFor(v.heroColor)
            val l1 = maxOf(v.heroColor.luminance(), ink.luminance()).toDouble()
            val l2 = minOf(v.heroColor.luminance(), ink.luminance()).toDouble()
            val contrast = (l1 + 0.05) / (l2 + 0.05)
            assertTrue(
                "Expected >= 3.0:1 non-text chevron contrast for ${v.aliasClassName}, got $contrast",
                contrast >= 3.0,
            )
        }
    }

    @Test
    fun customAccentPaletteProducesOpaqueThreeTierStaircase() {
        val custom = Color(0xFF3388CC)
        val p = LauncherIcon.paletteFor(custom)
        assertEquals(1f, p.heroColor.alpha)
        assertEquals(1f, p.tier2Color.alpha)
        assertEquals(1f, p.tier3Color.alpha)
        assertTrue(p.heroColor.luminance() > p.tier2Color.luminance())
        assertTrue(p.tier2Color.luminance() > p.tier3Color.luminance())
    }
}
