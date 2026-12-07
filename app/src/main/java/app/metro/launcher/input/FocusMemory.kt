package app.metro.launcher.input

import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusRequesterModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.requestFocus
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.lang.ref.WeakReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Remembers the last focused (or touched) element of one focus scope (a pane, a grid) and focuses it again on
 * [restore]. Elements join with [Modifier.focusMemory].
 */
@Stable
class FocusMemory internal constructor() {
    private val requesters = HashMap<Any, FocusRequester>()
    private val attached = HashMap<Any, Int>()

    var lastKey: Any? = null
        private set

    fun requester(key: Any): FocusRequester = requesters.getOrPut(key) { FocusRequester() }

    fun onFocused(key: Any) {
        lastKey = key
    }

    internal fun onAttached(key: Any) {
        attached[key] = (attached[key] ?: 0) + 1
    }

    internal fun onDetached(key: Any) {
        val next = (attached[key] ?: 0) - 1
        if (next <= 0) attached.remove(key) else attached[key] = next
    }

    /** Returns the [FocusRequester] for [lastKey] if attached, else [fallbackKey] if attached, else any attached key. */
    fun activeRequester(fallbackKey: Any? = null): FocusRequester? {
        val key = lastKey?.takeIf { (attached[it] ?: 0) > 0 }
            ?: fallbackKey?.takeIf { (attached[it] ?: 0) > 0 }
            ?: attached.keys.firstOrNull()
            ?: return null
        return requesters[key]
    }

    /** Focuses the remembered element; false when there is none or it is no longer composed. */
    fun restore(): Boolean {
        val r = requesters[lastKey ?: return false] ?: return false
        FocusQuiet.hush()
        return runCatching { r.requestFocus(FocusDirection.Enter) }.getOrDefault(false)
    }
}

/**
 * A [FocusMemory] that restores itself on ON_RESUME and on the first key event after touch mode ends (touch can
 * leave nothing focused). Pass [active] = false for scopes that are not current, so only one scope restores.
 */
@Composable
fun rememberFocusMemory(active: Boolean = true): FocusMemory {
    val memory = remember { FocusMemory() }
    val isActive by rememberUpdatedState(active)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (isActive) memory.restore()
    }
    val view = LocalView.current
    TouchModeEffect { inTouchMode ->
        // Posted so Compose has switched its input mode before the request.
        if (!inTouchMode && isActive) view.post { memory.restore() }
    }
    return memory
}

/**
 * Calls [onChange] whenever the window enters or leaves touch mode, while composed.
 *
 * The listener is removed from the observer it was added to. A composition is disposed after its view has left the
 * window, and `view.viewTreeObserver` then returns a new, empty observer: removing the listener from that one would
 * leave it on the window's observer for good, holding the whole disposed composition (every tile and its art) after
 * each DEEP in-game sleep.
 */
@Composable
fun TouchModeEffect(onChange: (inTouchMode: Boolean) -> Unit) {
    val view = LocalView.current
    val current by rememberUpdatedState(onChange)
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnTouchModeChangeListener { current(it) }
        val observer = view.viewTreeObserver
        observer.addOnTouchModeChangeListener(listener)
        onDispose {
            // A dead observer was a detached view's, merged into the window's when the view was attached.
            (if (observer.isAlive) observer else view.viewTreeObserver).removeOnTouchModeChangeListener(listener)
        }
    }
}

/** Joins [memory] under [key]: focus or a touch press marks it as the element to restore. Place before `focusable`. */
fun Modifier.focusMemory(memory: FocusMemory, key: Any): Modifier = this
    .then(FocusMemoryTrackElement(memory, key))
    .focusRequester(memory.requester(key))
    .onFocusChanged { if (it.isFocused) memory.onFocused(key) }
    .pointerInput(memory, key) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press) memory.onFocused(key)
            }
        }
    }

private data class FocusMemoryTrackElement(
    val memory: FocusMemory,
    val key: Any,
) : ModifierNodeElement<FocusMemoryTrackNode>() {
    override fun create() = FocusMemoryTrackNode(memory, key)
    override fun update(node: FocusMemoryTrackNode) = node.update(memory, key)
    override fun InspectorInfo.inspectableProperties() {
        name = "focusMemoryTrack"
        properties["key"] = key
    }
}

private class FocusMemoryTrackNode(
    private var memory: FocusMemory,
    private var key: Any,
) : Modifier.Node() {
    override fun onAttach() {
        memory.onAttached(key)
    }

    override fun onDetach() {
        memory.onDetached(key)
    }

    fun update(newMemory: FocusMemory, newKey: Any) {
        if (newMemory === memory && newKey == key) return
        if (isAttached) memory.onDetached(key)
        memory = newMemory
        key = newKey
        if (isAttached) memory.onAttached(key)
    }
}

/**
 * Marks an element that flyouts return focus to when they close. [app.metro.launcher.ui.components.MetroTile] and
 * the flyout rows already apply it; add it (before `focusable`) to any other focusable that opens a flyout.
 */
fun Modifier.focusReturnPoint(): Modifier = this then FocusReturnElement

private object FocusReturnElement : ModifierNodeElement<FocusReturnNode>() {
    override fun create() = FocusReturnNode()
    override fun update(node: FocusReturnNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "focusReturnPoint"
    }

    override fun equals(other: Any?) = other === this
    override fun hashCode() = 0x5E7F0C
}

internal class FocusReturnNode : Modifier.Node(), FocusEventModifierNode, FocusRequesterModifierNode {
    override fun onFocusEvent(focusState: FocusState) {
        if (focusState.isFocused) FocusReturn.record(this)
    }

    fun tryFocus(): Boolean = isAttached && runCatching { requestFocus() }.getOrDefault(false)
}

/**
 * The last focused [focusReturnPoint], captured by a layer (flyout, wizard) when it opens and focused again when it
 * closes. [pending] counts captured returns that have not run yet, so code that wants to move focus after a layer
 * closes can wait for the layer's own return instead of guessing a delay.
 */
internal object FocusReturn {
    private var last: WeakReference<FocusReturnNode>? = null
    private val pendingCount = MutableStateFlow(0)
    val pending: StateFlow<Int> = pendingCount.asStateFlow()

    fun record(node: FocusReturnNode) {
        last = WeakReference(node)
    }

    /** Captures the currently recorded element; the return stays [pending] until the ticket is run. */
    fun capture(): Ticket {
        pendingCount.update { it + 1 }
        return Ticket(last?.get())
    }

    class Ticket internal constructor(private val node: FocusReturnNode?) {
        private var done = false

        /** Focuses the captured element if it is still attached, then ends the pending return. Runs at most once. */
        fun run(): Boolean {
            if (done) return false
            done = true
            val focused = node?.let {
                FocusQuiet.hush()
                it.tryFocus()
            } ?: false
            pendingCount.update { it - 1 }
            return focused
        }
    }
}

/**
 * Decides whether a focus gain should tick. Focus the app moves by itself (the very first focus, restores, a flyout
 * taking focus as it opens) is silent; focus the user moves is not.
 */
internal object FocusQuiet {
    private var quietUntilMs = 0L
    private var anyFocusYet = false

    /** Silences focus gains for the next [ms]. */
    fun hush(ms: Long = 120L) {
        quietUntilMs = SystemClock.uptimeMillis() + ms
    }

    /** Call once per focus gain; true when that gain should play the FOCUS sound. */
    fun shouldTick(): Boolean {
        val first = !anyFocusYet
        anyFocusYet = true
        return !first && SystemClock.uptimeMillis() >= quietUntilMs
    }
}
