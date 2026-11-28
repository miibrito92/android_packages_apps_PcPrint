package org.lineageos.pcprint.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import org.lineageos.pcprint.core.KeyChord

/** Right click on a control; [onSecondary] gets the click's position in the window, for the context menu. */
@Composable
fun Modifier.onRightClick(onSecondary: (IntOffset) -> Unit): Modifier {
    val current by rememberUpdatedState(onSecondary)
    val origin = remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin.value = it.positionInRoot() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull()?.takeIf { event.type == PointerEventType.Press } ?: continue
                if (!event.buttons.isSecondaryPressed) continue
                change.consume()
                val at = origin.value + change.position
                current(IntOffset(at.x.toInt(), at.y.toInt()))
            }
        }
    }
}

/** Names of the keys the shortcut table (core Shortcuts) uses. */
private val KEY_NAMES: Map<Key, String> = mapOf(
    Key.N to "N", Key.P to "P", Key.R to "R", Key.S to "S",
    Key.F1 to "F1", Key.F5 to "F5",
    Key.DirectionLeft to "Left", Key.DirectionRight to "Right", Key.DirectionUp to "Up", Key.DirectionDown to "Down",
    Key.Delete to "Delete", Key.Enter to "Enter", Key.NumPadEnter to "Enter", Key.Escape to "Escape",
)

fun KeyEvent.toChord(): KeyChord? {
    val name = KEY_NAMES[key] ?: return null
    return KeyChord(name, ctrl = isCtrlPressed, shift = isShiftPressed, alt = isAltPressed)
}
