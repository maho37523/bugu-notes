package com.dspro.android.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

/** A horizontal drag on a directory row cancels its tap. Scrollable children get first use. */
internal fun Modifier.cancelDirectoryTapOnDrag(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed || !change.pressed || event.changes.size != 1) break
            val delta = change.position - down.position
            if (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) >= abs(delta.x)) break
            if (abs(delta.x) > viewConfiguration.touchSlop) {
                change.consume()
                break
            }
        }
    }
}

/** Hides IME after a short tap without consuming links, menus, selection or scrolling. */
internal fun Modifier.dismissKeyboardOnTap(hide: () -> Unit): Modifier = pointerInput(hide) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
        var moved = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop || event.changes.size > 1) moved = true
            if (!change.pressed) {
                if (!moved && change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) hide()
                break
            }
        } while (true)
    }
}
