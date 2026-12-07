package app.metro.launcher.system

import app.metro.launcher.core.FanMode
import app.metro.launcher.core.PerfMode
import app.metro.launcher.core.PerfSupport
import app.metro.launcher.core.RetroidControls
import app.metro.launcher.core.RetroidValue
import app.metro.launcher.core.isRetroidPocket6
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceGatingTest {

    @Test
    fun isRetroidPocket6_matchesOnlyRp6() {
        assertTrue(isRetroidPocket6("Moorechip", "Retroid Pocket 6"))
        assertTrue(isRetroidPocket6(" moorechip ", " retroid pocket 6 "))
        assertFalse(isRetroidPocket6("Moorechip", "Odin 2"))
        assertFalse(isRetroidPocket6("Google", "Pixel 9"))
        assertFalse(isRetroidPocket6(null, null))
    }

    @Test
    fun performanceController_absentPServerStaysNone() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = RetroidPerformanceController(
            exec = { Result.failure(IllegalStateException("PServerBinder not available")) },
            openPanel = { false },
            scope = scope,
        )
        controller.refresh()
        assertEquals(PerfSupport.NONE, controller.support.value)
        assertNull(controller.mode.value)
        assertNull(controller.fanMode.value)
        scope.cancel()
    }

    @Test
    fun performanceController_moorechipPServerBecomesDirect() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = RetroidPerformanceController(
            exec = { cmd ->
                when (cmd) {
                    PerfCommands.READ_MODE -> Result.success("1")
                    PerfCommands.READ_FAN -> Result.success("4")
                    else -> Result.success(null)
                }
            },
            openPanel = { false },
            scope = scope,
        )
        controller.refresh()
        assertEquals(PerfSupport.DIRECT, controller.support.value)
        assertEquals(PerfMode.PERFORMANCE, controller.mode.value)
        assertEquals(FanMode.SMART, controller.fanMode.value)
        scope.cancel()
    }

    @Test
    fun retroidControlsOff_isNoOp() = runBlocking {
        RetroidControls.Off.refresh()
        assertTrue(RetroidControls.Off.settings.value.isEmpty())
        assertFalse(RetroidControls.Off.set(RetroidValue.HZ_120))
    }
}
