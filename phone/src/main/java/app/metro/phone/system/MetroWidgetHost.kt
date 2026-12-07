package app.metro.phone.system

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

data class InstalledWidgetCandidate(
    val provider: ComponentName,
    val label: String,
    val minWidthDp: Int,
    val minHeightDp: Int,
    val info: AppWidgetProviderInfo,
)

/**
 * Custom `AppWidgetHostView` that detects a stationary long-press without stealing normal taps or scrollable widget
 * lists, allowing hosted Android widgets (`4x2` / `4x4`) to enter Windows Phone Start Edit Mode seamlessly!
 */
class MetroWidgetHostView(context: Context) : AppWidgetHostView(context) {
    var onMetroLongPress: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var longPressTriggered = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    private val longPressRunnable = Runnable {
        longPressTriggered = true
        onMetroLongPress?.invoke()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
            if (kotlin.math.abs(ev.x - downX) > touchSlop || kotlin.math.abs(ev.y - downY) > touchSlop) {
                handler?.removeCallbacks(longPressRunnable)
            }
        } else if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            handler?.removeCallbacks(longPressRunnable)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return onMetroLongPress != null
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(ev.x - downX) > touchSlop || kotlin.math.abs(ev.y - downY) > touchSlop) {
                    handler?.removeCallbacks(longPressRunnable)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler?.removeCallbacks(longPressRunnable)
                longPressTriggered = false
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) handler?.removeCallbacks(longPressRunnable)
        super.onWindowFocusChanged(hasWindowFocus)
    }

    override fun onDetachedFromWindow() {
        handler?.removeCallbacks(longPressRunnable)
        onMetroLongPress = null
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                longPressTriggered = false
                if (onMetroLongPress != null) {
                    handler?.postDelayed(longPressRunnable, longPressTimeout)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(ev.x - downX) > touchSlop || kotlin.math.abs(ev.y - downY) > touchSlop) {
                    handler?.removeCallbacks(longPressRunnable)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler?.removeCallbacks(longPressRunnable)
                if (longPressTriggered) {
                    longPressTriggered = false
                    return true
                }
            }
        }
        return if (longPressTriggered) true else super.onInterceptTouchEvent(ev)
    }
}

class MetroAppWidgetHost(context: Context) : AppWidgetHost(context, HOST_ID) {
    override fun onCreateView(
        context: Context,
        appWidgetId: Int,
        appWidget: AppWidgetProviderInfo?,
    ): AppWidgetHostView = MetroWidgetHostView(context)

    companion object {
        const val HOST_ID = 0x4D53 // "MS"
    }
}

/**
 * Manages Android AppWidget hosting inside sharp `4x2` / `4x4` Metro tiles. Starts listening ONLY when the launcher
 * is visible AND at least one widget tile is pinned so launchers with zero widgets incur zero IPC / binder overhead.
 */
class PhoneWidgetController(
    context: Context,
    visible: StateFlow<Boolean>,
    scope: CoroutineScope,
    hasPinnedWidgets: Flow<Boolean> = MutableStateFlow(true),
) {
    private val app = context.applicationContext
    val manager: AppWidgetManager = AppWidgetManager.getInstance(app)
    val host: MetroAppWidgetHost = MetroAppWidgetHost(app)
    private var listening = false

    init {
        scope.launch {
            combine(visible, hasPinnedWidgets) { isVisible, hasWidgets -> isVisible && hasWidgets }
                .distinctUntilChanged()
                .collect { shouldListen ->
                    if (shouldListen && !listening) {
                        if (runCatching { host.startListening() }.isSuccess) listening = true
                    } else if (!shouldListen && listening) {
                        runCatching { host.stopListening() }
                        listening = false
                    }
                }
        }
    }

    fun listInstalledWidgets(): List<InstalledWidgetCandidate> {
        val pm = app.packageManager
        val providers = runCatching { manager.getInstalledProvidersForProfile(Process.myUserHandle()) }
            .getOrDefault(emptyList())
        return providers.mapNotNull { info ->
            val label = runCatching { info.loadLabel(pm) }.getOrNull()?.trim().orEmpty()
                .ifEmpty { info.provider.shortClassName }
            val density = app.resources.displayMetrics.density.coerceAtLeast(1f)
            InstalledWidgetCandidate(
                provider = info.provider,
                label = label,
                minWidthDp = (info.minWidth / density).toInt(),
                minHeightDp = (info.minHeight / density).toInt(),
                info = info,
            )
        }.sortedBy { it.label.lowercase() }
    }

    fun allocateId(): Int = host.allocateAppWidgetId()

    fun deleteId(appWidgetId: Int) {
        if (appWidgetId >= 0) runCatching { host.deleteAppWidgetId(appWidgetId) }
    }

    fun tryBindDirect(appWidgetId: Int, provider: ComponentName): Boolean =
        runCatching { manager.bindAppWidgetIdIfAllowed(appWidgetId, provider) }.getOrDefault(false)

    fun createView(activityContext: Context, appWidgetId: Int): MetroWidgetHostView? {
        val info = manager.getAppWidgetInfo(appWidgetId) ?: return null
        return runCatching {
            (host.createView(activityContext, appWidgetId, info) as MetroWidgetHostView).apply {
                setPadding(0, 0, 0, 0)
            }
        }.getOrNull()
    }
}
