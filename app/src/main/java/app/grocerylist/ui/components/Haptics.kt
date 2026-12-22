package app.grocerylist.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import app.grocerylist.data.PhoneSettings

/**
 * One vibration for each tap that a child control takes. It only observes (Final pass, nothing consumed):
 * a tap counts when a child consumed its up event and no move of the gesture was consumed before it.
 */
fun Modifier.tapHaptics(): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val settings = remember(context) { PhoneSettings(context) }
    Modifier.pointerInput(haptic) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                if (change.changedToUpIgnoreConsumed()) {
                    if (change.isConsumed && settings.tapHapticsOn) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    break
                }
                if (change.isConsumed) break
            }
        }
    }
}
