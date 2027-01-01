package eu.kanade.presentation.novel

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult

@Composable
internal fun Modifier.wordTap(layout: State<TextLayoutResult?>, start: (Int) -> Unit): Modifier {
    val latest = rememberUpdatedState(start)
    return pointerInput(layout) {
        var previous = -10000L
        var position = Offset.Zero
        awaitEachGesture {
            // Selection may consume the up event. Observe both edges before it, without consuming either.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val config = viewConfiguration
            var up: PointerInputChange
            do {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                if (change == null || change.id != down.id ||
                    change.uptimeMillis - down.uptimeMillis >= config.longPressTimeoutMillis ||
                    (down.position - change.position).getDistance() > config.touchSlop
                ) {
                    previous = -10000L
                    return@awaitEachGesture
                }
                up = change
            } while (up.pressed)
            if (down.uptimeMillis - previous in config.doubleTapMinTimeMillis..config.doubleTapTimeoutMillis &&
                (position - up.position).getDistance() <= config.touchSlop * 2
            ) {
                previous = -10000L
                layout.value?.wordAt(up.position)?.let(latest.value)
            } else {
                previous = up.uptimeMillis
                position = up.position
            }
        }
    }
}

internal fun TextLayoutResult.wordAt(point: Offset): Int? {
    val text = layoutInput.text.text
    val caret = getOffsetForPosition(point)
    for (i in caret downTo maxOf(0, caret - 2)) {
        if (i !in text.indices || !getBoundingBox(i).contains(point)) continue
        val word = getWordBoundary(i)
        if (text.substring(word.start, word.end).codePoints().anyMatch(Character::isLetterOrDigit)) {
            return word.start
        }
    }
    return null
}
