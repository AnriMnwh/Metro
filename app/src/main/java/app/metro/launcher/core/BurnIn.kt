package app.metro.launcher.core

const val BURN_IN_SHIFT_PERIOD_MS = 180_000L
const val BURN_IN_IDLE_MS = 120_000L
const val BURN_IN_DIM_ALPHA = 0.6f

data class Shift(val x: Int, val y: Int) // design px

// The centre, then the ring of the eight outer points; every move (wrap included) is ≤ 3 px per axis. Step 0 is the
// centre, so a freshly shown screen sits exactly on the spec layout.
private val ORBIT = listOf(
    Shift(0, 0), Shift(-3, -3), Shift(0, -3), Shift(3, -3), Shift(3, 0), Shift(3, 3),
    Shift(0, 3), Shift(-3, 3), Shift(-3, 0),
)

/** 9-point loop over {-3,0,3}²; consecutive steps differ by ≤ 3 px per axis; period 9. */
fun burnInShift(step: Int): Shift = ORBIT[Math.floorMod(step, ORBIT.size)]
