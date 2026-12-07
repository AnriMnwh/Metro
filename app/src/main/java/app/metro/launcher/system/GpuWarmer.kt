package app.metro.launcher.system

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the GPU out of its idle power collapse while the user is navigating.
 *
 * The RP6's Adreno slumbers 80 ms after its last submission (`/sys/class/kgsl/kgsl-3d0/idle_timer`). The next
 * submission, normally the first frame after a key press, then waits 6–8 ms inside `IOCTL_KGSL_GPU_COMMAND` while
 * the kernel powers the GPU back up, so that frame and the next one miss their 120 Hz deadline. For [WARM_MS] after
 * each input event this clears a private 1×1 pbuffer every [PERIOD_MS], so the GPU stays awake between key presses
 * and the frame that follows a key press finds it ready. Nothing runs outside that window, and [release] (on stop)
 * ends the thread and frees the GL context, so this costs nothing while a game is in front.
 *
 * Main-thread API: call [poke] for every input event and [release] when Metro stops being visible.
 */
class GpuWarmer {
    @Volatile private var deadline = 0L
    private var worker: Worker? = null

    fun poke() {
        deadline = SystemClock.uptimeMillis() + WARM_MS
        (worker ?: Worker().also { worker = it }).wake()
    }

    fun release() {
        deadline = 0L
        worker?.quit()
        worker = null
    }

    /** One thread and its GL context; every field below except [scheduled] is touched only on that thread. */
    private inner class Worker {
        private val thread = HandlerThread("MetroGpuWarm").apply { start() }
        private val handler = Handler(thread.looper)
        private val scheduled = AtomicBoolean(false)
        private var gl: PbufferGl? = null
        private var unavailable = false
        private var frame = 0

        private val tick = object : Runnable {
            override fun run() {
                if (unavailable || SystemClock.uptimeMillis() >= deadline) {
                    scheduled.set(false)
                    return
                }
                val context = gl ?: PbufferGl.create().also { gl = it }
                if (context == null) {
                    unavailable = true
                    scheduled.set(false)
                    return
                }
                context.kick(frame++)
                handler.postDelayed(this, PERIOD_MS)
            }
        }

        fun wake() {
            if (scheduled.compareAndSet(false, true)) handler.post(tick)
        }

        fun quit() {
            handler.removeCallbacksAndMessages(null)
            handler.post {
                gl?.destroy()
                gl = null
            }
            thread.quitSafely()
        }
    }

    private class PbufferGl private constructor(
        private val display: EGLDisplay,
        private val context: EGLContext,
        private val surface: EGLSurface,
    ) {
        /** A clear that differs from the previous one, flushed, so the driver submits it to the GPU. */
        fun kick(frame: Int) {
            GLES20.glClearColor((frame and 1).toFloat(), 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glFlush()
        }

        fun destroy() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            // No eglTerminate: the display is the process-wide one hwui renders with.
            EGL14.eglReleaseThread()
        }

        companion object {
            fun create(): PbufferGl? {
                val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (display == EGL14.EGL_NO_DISPLAY) return null
                val version = IntArray(2)
                if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                val wanted = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE,
                )
                if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
                val config = configs[0] ?: return null
                val context = EGL14.eglCreateContext(
                    display, config, EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
                )
                if (context == EGL14.EGL_NO_CONTEXT) return null
                val surface = EGL14.eglCreatePbufferSurface(
                    display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
                )
                if (surface == EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroyContext(display, context)
                    return null
                }
                val gl = PbufferGl(display, context, surface)
                if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    gl.destroy()
                    return null
                }
                return gl
            }
        }
    }

    private companion object {
        /** How long after the last input event the GPU is kept awake. */
        const val WARM_MS = 1_500L

        /** Under the 80 ms Adreno idle timer, with room for scheduling delay. */
        const val PERIOD_MS = 50L
    }
}
