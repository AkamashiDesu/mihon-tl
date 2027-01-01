package eu.kanade.presentation.novel

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult

@Composable
internal fun Modifier.wordTap(layout: State<TextLayoutResult?>, start: (Int) -> Unit): Modifier {
    val latest = rememberUpdatedState(start)
    return pointerInput(layout) {
        var previous = -10000L
        var position = Offset.Zero
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val up = waitForUpOrCancellation()
            val config = viewConfiguration
            if (up == null || up.uptimeMillis - down.uptimeMillis >= config.longPressTimeoutMillis ||
                (down.position - up.position).getDistance() > config.touchSlop
            ) {
                previous = -10000L
                return@awaitEachGesture
            }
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
