package app.metro.launcher.core

import kotlin.math.abs
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue

class BurnInTest {
    @Test fun orbitStaysInBounds() {
        // Bug: offset leaves ±3.
        for (i in -20..40) {
            val s = burnInShift(i)
            assertTrue("step $i", abs(s.x) <= 3 && abs(s.y) <= 3)
        }
    }

    @Test fun everyStepMovesByAtMostThree() {
        // Bugs: consecutive steps equal (no movement); jump > 3 px (visible hop), including the wrap.
        for (i in 0..18) {
            val a = burnInShift(i)
            val b = burnInShift(i + 1)
            assertNotEquals("step $i", a, b)
            assertTrue("hop at $i", abs(a.x - b.x) <= 3 && abs(a.y - b.y) <= 3)
        }
    }

    @Test fun periodIsNine() {
        // Bug: period ≠ 9 (repeats early or never closes).
        val seen = (0 until 9).map { burnInShift(it) }.toSet()
        assertEquals(9, seen.size)
        for (i in 0..20) assertEquals("step $i", burnInShift(i), burnInShift(i + 9))
    }

    @Test fun firstStepIsTheSpecLayout() {
        // Bug: the first step was (-3, -3), so every pivot and chrome edge sat 3 px off the layout spec at launch.
        assertEquals(Shift(0, 0), burnInShift(0))
    }
}
