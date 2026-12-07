package app.metro.launcher.system

import android.os.Process
import java.io.File

/**
 * Keeps Metro's UI thread off the little cores while Metro is in front.
 *
 * After a pause of half a second the scheduler (Qualcomm WALT) has decayed the UI thread's load and wakes it on a
 * little core (RP6: Cortex-A510). The work a key press triggers (key dispatch, the pane change's recomposition, layout,
 * draw recording) then takes 6–10 ms instead of 1–2 ms, and the frame after it misses its 120 Hz vsync. A power-HAL
 * hint (ADPF) does not help: WALT ignores utilization clamps for tasks below `sched_min_task_util_for_uclamp`.
 *
 * The cores are chosen at runtime from `cpu_capacity`: every core above the smallest capacity. When the capacities
 * cannot be read or are all alike (the emulator), or the library or the syscall fails, this is a silent no-op.
 * Main thread only: [pin] when Metro starts and on every input-down (one syscall, which also moves the running thread
 * at once; the kernel may reset the affinity when the process changes cpuset), [unpin] before Metro stops.
 */
object UiCoreAffinity {
    private var error = runCatching { System.loadLibrary("metro") }.fold({ 0 }, { -1 })
    private var pinned = false

    /** The cores above the smallest capacity, and every core; null when the cores are alike or unreadable. */
    private val masks: Pair<Long, Long>? by lazy(LazyThreadSafetyMode.NONE) { readMasks() }

    /** For the internal-tools log: off (no library, unreadable or alike cores), error errno, pinned mask or unpinned. */
    val state: String
        get() = when {
            error == -1 || masks == null -> "off"
            error != 0 -> "error $error"
            pinned -> "pinned 0x${masks!!.first.toString(16)}"
            else -> "unpinned"
        }

    fun pin() {
        if (error != 0) return
        val (big, _) = masks ?: return
        pinned = applyMask(big)
    }

    fun unpin() {
        if (!pinned) return
        pinned = false
        applyMask(masks!!.second)
    }

    private fun applyMask(mask: Long): Boolean {
        error = setAffinity(Process.myTid(), mask)
        return error == 0
    }

    private fun readMasks(): Pair<Long, Long>? {
        val capacities = File("/sys/devices/system/cpu").listFiles()?.mapNotNull { dir ->
            val cpu = dir.name.removePrefix("cpu").toIntOrNull()?.takeIf { it in 0..63 } ?: return@mapNotNull null
            runCatching { cpu to File(dir, "cpu_capacity").readText().trim().toInt() }.getOrNull()
        }
        if (capacities.isNullOrEmpty()) return null
        val smallest = capacities.minOf { it.second }
        val big = capacities.filter { it.second > smallest }.fold(0L) { m, (cpu, _) -> m or (1L shl cpu) }
        val all = capacities.fold(0L) { m, (cpu, _) -> m or (1L shl cpu) }
        return if (big == 0L) null else big to all
    }

    fun purge() {
        if (error != -1) runCatching { purgeNativeHeap() }
    }

    /** Returns 0 or the errno of sched_setaffinity(2) for thread [tid] of this process. */
    @JvmStatic
    private external fun setAffinity(tid: Int, mask: Long): Int

    @JvmStatic
    private external fun purgeNativeHeap(): Int
}
