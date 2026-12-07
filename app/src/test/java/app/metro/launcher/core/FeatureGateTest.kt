package app.metro.launcher.core

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureGateTest {
    /** A source that counts how often it is built and how many collections of it are running. */
    private class Source {
        var built = 0
        var running = 0

        fun create() = flow {
            running++
            try {
                emit("live")
                awaitCancellation()
            } finally {
                running--
            }
        }.also { built++ }
    }

    private suspend fun until(what: String, cond: () -> Boolean) {
        withTimeoutOrNull(2_000) { while (!cond()) yield() } ?: throw AssertionError("timed out waiting for: $what")
    }

    /** Bug: a gated source is built or started while its feature is off. */
    @Test fun sourceIsNeverBuiltWhileOff() = runBlocking {
        val on = MutableStateFlow(false)
        val src = Source()
        val seen = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { gate(on, "off", src::create).collect { seen += it } }
        until("off value emitted") { seen == listOf("off") }
        repeat(20) { yield() }
        assertEquals(0, src.built)
        assertEquals(listOf("off"), seen)
        job.cancel()
    }

    /** Bug: switching a feature off leaves its source collecting (receivers, observers, callbacks stay live). */
    @Test fun switchingOffStopsTheSourceAndEmitsTheOffValue() = runBlocking {
        val on = MutableStateFlow(true)
        val src = Source()
        val seen = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { gate(on, "off", src::create).collect { seen += it } }
        until("source running") { src.running == 1 }

        on.value = false
        until("source stopped") { src.running == 0 }
        until("off value emitted") { seen.lastOrNull() == "off" }

        on.value = true
        until("source restarted") { src.running == 1 }
        assertEquals(2, src.built)
        job.cancel()
    }

    /** Bug: one press on a data-deleting toggle wipes the data with no confirmation, or a child turns on under an off parent. */
    @Test fun deletingSwitchNeedsConfirmationAndChildFollowsParent() {
        val prefs = LauncherPrefs()
        assertEquals(null, prefs.switched(Feature.GAME_ART, on = false))
        assertEquals(false, prefs.switched(Feature.GAME_ART, on = false, confirmed = true)!!.isOn(Feature.GAME_ART))

        val paneOff = prefs.switched(Feature.WHATS_ON, on = false)!!.switched(Feature.NOW_PLAYING, on = false)
        assertEquals(null, paneOff)
    }
}
