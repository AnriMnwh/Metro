package app.metro.launcher.guide

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Display
import android.widget.Toast
import app.metro.launcher.core.AppKey
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.ForegroundSession
import app.metro.launcher.ui.guide.InGameActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the in-game Guide's own rows do. Every action removes the overlay first, so nothing of Metro's is on screen
 * when the system acts (Home, the force-stop, the screenshot) or another screen opens. Main thread only.
 */
internal class InGameActionsImpl(
    private val service: AccessibilityService,
    private val overlay: GuideOverlay,
    private val graph: AppGraph,
    private val scope: CoroutineScope,
) {
    val actions = InGameActions(
        home = ::home,
        closeGame = ::closeGame,
        screenshot = ::screenshot,
        close = overlay::close,
        leave = ::leave,
        snap = ::snap,
    )

    private fun home() {
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        overlay.close()
    }

    /**
     * Home first, so the game is in the background (and has had a moment to pause) when it is force-stopped. The
     * confirm page may have been up for a while: only the session it named is closed, if that is still in front.
     */
    private fun closeGame(session: ForegroundSession) {
        scope.launch {
            val current = graph.usage.foregroundSession()
            overlay.close()
            if (current?.packageName != session.packageName || current.sinceMs != session.sinceMs) {
                toast("${session.label} is no longer in front")
                return@launch
            }
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            delay(CLOSE_GAME_DELAY_MS)
            if (graph.guide.closeApp(session.packageName)) {
                // The run ends with the game, so the next A on the ROM launches it fresh instead of resuming.
                graph.roms.markEnded(session.packageName)
            } else {
                toast("Couldn't close ${session.label}")
            }
        }
    }

    private fun leave(then: () -> Unit) {
        overlay.close()
        then()
    }

    /**
     * Snaps [side] beside the app the Guide opened over. The overlay goes first so the trampoline starts over the
     * game itself; without a known session the controller falls back to the last foreground app.
     */
    private fun snap(side: AppKey) {
        val pkg = overlay.currentSession?.packageName
        overlay.close()
        scope.launch {
            val main = pkg?.let { p -> graph.apps.apps.value.firstOrNull { it.packageName == p }?.key }
            if (!graph.snap.snap(side, main)) toast("Couldn't open side by side")
        }
    }

    private fun screenshot() {
        val pkg = overlay.currentSession?.packageName
        overlay.close()
        // Let the removal reach the screen before the capture.
        scope.launch {
            delay(SCREENSHOT_SETTLE_MS)
            capture(pkg, retry = true)
        }
    }

    private fun capture(pkg: String?, retry: Boolean) {
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            service.mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    scope.launch { toast(if (save(result, pkg)) "Screenshot saved" else "Couldn't save the screenshot") }
                }

                override fun onFailure(errorCode: Int) {
                    val tooSoon = errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                    if (tooSoon && retry) {
                        // The system allows one capture per second; one more try once that has passed.
                        scope.launch {
                            delay(SCREENSHOT_INTERVAL_MS)
                            capture(pkg, retry = false)
                        }
                    } else {
                        Log.w(TAG, "takeScreenshot failed: $errorCode")
                        toast(if (tooSoon) "Too soon for another screenshot" else "Couldn't take a screenshot")
                    }
                }
            },
        )
    }

    /** Writes a PNG to Pictures/Screenshots, where the Activity pane's captures pick it up. Needs no permission. */
    private suspend fun save(result: AccessibilityService.ScreenshotResult, pkg: String?): Boolean =
        withContext(Dispatchers.IO) {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val safePkg = pkg?.replace(Regex("[^A-Za-z0-9._-]"), "_")?.take(80)?.takeIf { it.isNotEmpty() }
            val name = if (safePkg != null) "Screenshot_${stamp}_$safePkg.png" else "Screenshot_$stamp.png"
            // A hardware bitmap cannot be compressed; copy it to a software one, then free the buffer.
            val bitmap = result.hardwareBuffer.use { buffer ->
                val wrapped = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@use null
                wrapped.copy(Bitmap.Config.ARGB_8888, false).also { wrapped.recycle() }
            } ?: return@withContext false
            try {
                write(bitmap, name)
            } finally {
                bitmap.recycle()
            }
        }

    private fun write(bitmap: Bitmap, name: String): Boolean {
        val resolver = service.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Screenshots")
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return false
        val written = try {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
        } catch (e: IOException) {
            Log.w(TAG, "screenshot write failed", e)
            false
        }
        if (!written) {
            resolver.delete(uri, null, null)
            return false
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return true
    }

    private fun toast(text: String) {
        Toast.makeText(service, text, Toast.LENGTH_SHORT).show()
    }
}

private const val TAG = "MetroGuide"
private const val CLOSE_GAME_DELAY_MS = 500L
private const val SCREENSHOT_SETTLE_MS = 120L
private const val SCREENSHOT_INTERVAL_MS = 1_000L
