package app.metro.launcher.input

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.TraversableNode.Companion.TraverseDescendantsAction.CancelTraversal
import androidx.compose.ui.node.TraversableNode.Companion.TraverseDescendantsAction.ContinueTraversal
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.node.traverseDescendants
import androidx.compose.ui.platform.InspectorInfo
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.padActionOf

/**
 * Controller input for an element or a container. Place it BEFORE the element's `focusable`/`clickable`.
 *
 * - [PadAction.CONFIRM] reaches only the padInput attached directly to the focused element, fires on key-up, and
 *   that handler owns the click (the down/up pair is always consumed there, so a `clickable` on the same element
 *   never sees it). Containers never receive CONFIRM.
 * - Every other action fires on key-down (repeats are swallowed, not re-fired), innermost padInput first: a tile's
 *   MENU wins over a container's, a flyout's BACK over the root's. Returning true consumes the down and its up.
 * - START/SELECT/X/Y are consumed in both directions by the outermost padInput even when unhandled, so the
 *   Generic.kcm fallbacks (START→DPAD_CENTER, SELECT→MENU, Y→SPACE) never fire.
 */
fun Modifier.padInput(onAction: (PadAction) -> Boolean): Modifier = this then PadInputElement(onAction)

private class PadInputElement(val onAction: (PadAction) -> Boolean) : ModifierNodeElement<PadInputNode>() {
    override fun create() = PadInputNode(onAction)
    override fun update(node: PadInputNode) {
        node.onAction = onAction
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "padInput"
    }

    override fun equals(other: Any?) = other is PadInputElement && other.onAction === onAction
    override fun hashCode() = onAction.hashCode()
}

private object PadInputTraverseKey

private class PadInputNode(var onAction: (PadAction) -> Boolean) :
    Modifier.Node(), KeyInputModifierNode, FocusEventModifierNode, TraversableNode {

    override val traverseKey: Any get() = PadInputTraverseKey

    private var selfFocused = false
    private var confirmHeld = NO_KEY

    /** Key codes whose down this node consumed; their up is consumed too. */
    private val held = HashSet<Int>(4)

    override fun onFocusEvent(focusState: FocusState) {
        selfFocused = focusState.isFocused
        if (!selfFocused) confirmHeld = NO_KEY
    }

    override fun onDetach() {
        held.clear()
        confirmHeld = NO_KEY
    }

    // Preview runs before the focused element's own handlers, so CONFIRM is taken before a clickable can click.
    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        if (!selfFocused || padActionOf(code) != PadAction.CONFIRM) return false
        // A container with no focus target of its own sees a focused direct child as "self": defer to that child.
        if (native.action == NativeKeyEvent.ACTION_DOWN && confirmHeld != code && hasFocusedPadDescendant()) return false
        return when (native.action) {
            NativeKeyEvent.ACTION_DOWN -> {
                if (native.repeatCount == 0) confirmHeld = code
                confirmHeld == code
            }
            NativeKeyEvent.ACTION_UP -> {
                if (confirmHeld != code) return false
                confirmHeld = NO_KEY
                if (!native.isCanceled) onAction(PadAction.CONFIRM)
                true
            }
            else -> false
        }
    }

    // Bubble phase: the focused element first, then outwards, so the innermost handler wins.
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val native = event.nativeKeyEvent
        val code = native.keyCode
        val action = padActionOf(code) ?: return false
        val handled = action != PadAction.CONFIRM && when (native.action) {
            NativeKeyEvent.ACTION_DOWN ->
                if (native.repeatCount == 0) onAction(action).also { if (it) held.add(code) } else code in held
            NativeKeyEvent.ACTION_UP -> held.remove(code)
            else -> false
        }
        return handled || (code in ALWAYS_CONSUMED && isOutermost())
    }

    private fun isOutermost(): Boolean {
        var outer = true
        traverseAncestors(PadInputTraverseKey) { outer = false; false }
        return outer
    }

    private fun hasFocusedPadDescendant(): Boolean {
        var found = false
        traverseDescendants(PadInputTraverseKey) {
            found = (it as PadInputNode).selfFocused
            if (found) CancelTraversal else ContinueTraversal
        }
        return found
    }

    private companion object {
        const val NO_KEY = Int.MIN_VALUE
        val ALWAYS_CONSUMED = setOf(
            NativeKeyEvent.KEYCODE_BUTTON_START, NativeKeyEvent.KEYCODE_BUTTON_SELECT,
            NativeKeyEvent.KEYCODE_BUTTON_X, NativeKeyEvent.KEYCODE_BUTTON_Y,
        )
    }
}
