package app.metro.launcher.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class GameSessionTest {
    private val ignore = setOf("metro", "launcher")

    private fun r(at: Long, id: String) = UsageEvt(at, id, UsageKind.RESUMED)
    private fun p(at: Long, id: String) = UsageEvt(at, id, UsageKind.PAUSED)

    @Test fun cases() {
        val cases = listOf(
            // Bug: session restarts on PAUSED→RESUMED of the same game (permission dialog).
            Triple("same id resume keeps start", listOf(r(100, "g"), p(200, "g"), r(210, "g")), OpenSession("g", 100)),
            // Bug: Metro or a launcher reported as the game.
            Triple("metro in front", listOf(r(100, "g"), p(200, "g"), r(210, "metro")), null),
            Triple("launcher in front", listOf(r(100, "launcher")), null),
            // Bug: session continues across SCREEN_OFF.
            Triple("screen off ends", listOf(r(100, "g"), UsageEvt(150, "", UsageKind.SCREEN_OFF), r(900, "g")), OpenSession("g", 900)),
            Triple("screen off alone", listOf(r(100, "g"), UsageEvt(150, "", UsageKind.SCREEN_OFF)), null),
            // Bug: a game paused behind a Settings panel reported as in front.
            Triple("paused game", listOf(r(100, "g"), p(200, "g")), null),
            Triple("other app replaces", listOf(r(100, "g"), p(200, "g"), r(210, "s")), OpenSession("s", 210)),
        )
        for ((name, events, expected) in cases) assertEquals(name, expected, currentSession(events, ignore))
        assertNull(currentSession(emptyList(), ignore))
    }
}
