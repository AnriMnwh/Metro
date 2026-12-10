package app.metro.core

import androidx.compose.ui.graphics.Color
import app.metro.core.ui.TileTextColor
import app.metro.core.ui.resolveTileContentColor
import org.junit.Assert.assertEquals
import org.junit.Test

class TileTextColorTest {

    @Test
    fun resolveTileContentColor_respectsAutoWhiteAndBlack() {
        val autoSample = Color(0xFF123456)
        assertEquals(autoSample, resolveTileContentColor(TileTextColor.AUTO, autoSample))
        assertEquals(Color.White, resolveTileContentColor(TileTextColor.WHITE, Color.Black))
        assertEquals(Color.Black, resolveTileContentColor(TileTextColor.BLACK, Color.White))
    }
}
