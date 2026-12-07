package app.metro.launcher.ui.snap

import app.metro.launcher.core.AppEntry
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.SnapController
import app.metro.launcher.core.SnapSupport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SnapPickerTest {
    private fun app(name: String) = AppEntry(AppKey("p.$name/.Main"), "p.$name", name, false, false, 0L, 0L)

    private class FakeSnap(private val ok: Boolean) : SnapController {
        override val support = SnapSupport.HALF
        override suspend fun candidates(excludePackage: String?): List<AppEntry> = emptyList()
        override suspend fun snap(side: AppKey, main: AppKey?): Boolean = ok
    }

    /** Bug: the picker closes before snap() answers, so a failed split leaves no picker and no reason. */
    @Test fun failureKeepsThePickerOpenWithAReason() = runBlocking {
        var closed = 0
        val reason = snapBeside(FakeSnap(ok = false), app("Notes"), app("Racer"), close = { closed++ })
        assertNotNull(reason)
        assertEquals(0, closed)

        assertNull(snapBeside(FakeSnap(ok = true), app("Notes"), app("Racer"), close = { closed++ }))
        assertEquals(1, closed)
    }
}
