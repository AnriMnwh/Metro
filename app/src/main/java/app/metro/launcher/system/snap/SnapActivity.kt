package app.metro.launcher.system.snap

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * The Snap trampoline (docs/SNAP.md, mechanism A): a translucent activity in its own task that runs the proven step
 * plan on a main-thread handler. X plain-starts the side app, M puts the main app into the main stage, S starts the
 * side app adjacent, M again before finishing keeps the main stage filled, and a last M gives the main app focus.
 * On API 33 (RP6), `finish()` runs right before the final M as proven in docs/SNAP.md; on API 34+ `finish()` runs
 * after the final M so BAL never blocks it. Plain [Activity]: inflates nothing.
 */
class SnapActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated trampoline would replay the plan out of order.
        if (savedInstanceState != null) {
            finish()
            return
        }
        val side = launchIntent(intent.getStringExtra(EXTRA_SIDE))
        val main = launchIntent(intent.getStringExtra(EXTRA_MAIN))
        if (side == null || main == null || side.component?.packageName == main.component?.packageName) {
            Log.w(TAG, "invalid snap pair")
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        handler.postDelayed({ start(side, PLAIN) }, 0L)
        handler.postDelayed({ start(main, PLAIN) }, STEP_MAIN_MS)
        handler.postDelayed({ start(side, ADJACENT) }, STEP_ADJACENT_MS)
        if (Build.VERSION.SDK_INT >= 34) {
            handler.postDelayed({ start(main, PLAIN) }, STEP_FINISH_MS)
            handler.postDelayed({
                start(main, PLAIN)
                finish()
            }, STEP_FOCUS_MS)
        } else {
            handler.postDelayed({
                start(main, PLAIN)
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }, STEP_FINISH_MS)
            handler.postDelayed({ start(main, PLAIN) }, STEP_FOCUS_MS)
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 34 || !isFinishing) handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** The launcher intent for a flattened component, or null when it is not installed and launchable. */
    private fun launchIntent(flat: String?): Intent? {
        val cn = flat?.let(ComponentName::unflattenFromString) ?: return null
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
        val info = packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        if (!info.exported || !info.isEnabled) return null
        return intent
    }

    private fun start(target: Intent, flags: Int) {
        try {
            startActivity(Intent(target).setFlags(flags))
        } catch (e: RuntimeException) {
            Log.w(TAG, "snap step failed for ${target.component}", e)
        }
    }

    companion object {
        const val EXTRA_SIDE = "side"
        const val EXTRA_MAIN = "main"
        private const val TAG = "MetroSnap"
        private const val PLAIN = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        private const val ADJACENT = Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK
        // Step times from onCreate (docs/SNAP.md plan, gaps lengthened for cold side apps).
        private const val STEP_MAIN_MS = 1_200L
        private const val STEP_ADJACENT_MS = 2_000L
        private const val STEP_FINISH_MS = 2_800L
        private const val STEP_FOCUS_MS = 3_500L
    }
}
