package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlin.math.abs

/**
 * Dragging up or down puts the keyboard away, so what it covered can be read. It only watches the finger, so it also works
 * where everything fits and nothing scrolls. Call it inside the dialog that holds the field: each window has its own focus.
 */
@Composable
internal fun Modifier.scrollHidesKeyboard(): Modifier {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return pointerInput(focus, keyboard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val moved = change.position - down.position
                if (moved.getDistance() < viewConfiguration.touchSlop) continue
                // Sideways is moving the cursor or a slider.
                if (abs(moved.y) > abs(moved.x)) { keyboard?.hide(); focus.clearFocus() }
                break
            }
        }
    }
}
