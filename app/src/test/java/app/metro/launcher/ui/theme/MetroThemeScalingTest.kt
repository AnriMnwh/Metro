package app.metro.launcher.ui.theme

import androidx.compose.ui.unit.dp
import app.metro.launcher.ui.components.fullScreenCenterCrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroThemeScalingTest {

    @Test
    fun metroDesignDensity_keepsHeightScaleInLandscapeAndSquare_clampsPortrait() {
        assertEquals(1.0f, metroDesignDensity(1920, 1080), 0.001f)
        assertEquals(1.0f, metroDesignDensity(2400, 1080), 0.001f)
        assertEquals(720f / 1080f, metroDesignDensity(960, 720), 0.001f)
        assertEquals(1.0f, metroDesignDensity(1080, 1080), 0.001f)
        assertEquals(1.0f, metroDesignDensity(1080, 2400), 0.001f)
        assertEquals(720f / 1080f, metroDesignDensity(720, 1600), 0.001f)
        assertEquals(2076f / 1080f, metroDesignDensity(2076, 2152), 0.001f)
    }

    @Test
    fun safeInsets_preservesBaseWhenZero_expandsForCutouts() {
        val none = SafeInsets()
        assertEquals(Metro.Dimens.LeftMargin, none.marginStart())
        assertEquals(Metro.Dimens.LeftMargin, none.marginEnd())

        val cutout = SafeInsets(start = 80.dp, end = 90.dp)
        assertEquals(116.dp, cutout.marginStart())
        assertEquals(126.dp, cutout.marginEnd())
    }

    @Test
    fun safeInsetsFromCutout_swapsLeftAndRightInRtl() {
        assertEquals(SafeInsets(start = 40.dp, end = 10.dp), safeInsetsFromCutout(80, 20, density = 2f, rtl = false))
        assertEquals(SafeInsets(start = 10.dp, end = 40.dp), safeInsetsFromCutout(80, 20, density = 2f, rtl = true))
    }

    @Test
    fun fullScreenCenterCrop_coversEveryAspectRatioWithoutStretching() {
        val viewports = listOf(
            1920f to 1080f, // 16:9 handheld
            2364f to 1080f, // 21:9 cover screen
            2152f to 2076f, // Z Fold unfolded landscape
            2076f to 2152f, // Z Fold unfolded portrait
            1080f to 2400f, // Tall phone portrait
        )
        for ((vw, vh) in viewports) {
            val (offset, size) = fullScreenCenterCrop(imgW = 1920, imgH = 1080, dstW = vw, dstH = vh)
            assertTrue(offset.x >= 0 && offset.y >= 0)
            assertTrue(offset.x + size.width <= 1920)
            assertTrue(offset.y + size.height <= 1080)
            val srcAspect = size.width.toFloat() / size.height.toFloat()
            val dstAspect = vw / vh
            assertEquals("Aspect ratio mismatch for ${vw}x$vh", dstAspect, srcAspect, 0.02f)
        }
    }
}
