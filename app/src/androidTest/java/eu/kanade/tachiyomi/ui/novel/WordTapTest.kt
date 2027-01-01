package eu.kanade.tachiyomi.ui.novel

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.presentation.novel.wordAt
import eu.kanade.presentation.novel.wordTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WordTapTest {
    @Test
    fun doubleTapWrappedTextWithSelectionEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, NovelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val ready = CountDownLatch(1)
        val layout = mutableStateOf<TextLayoutResult?>(null)
        val text = "One two three four five six seven.\n🌼 “Mùa xuân!”"
        val results = mutableListOf<Int>()
        try {
            lateinit var view: ComposeView
            instrumentation.runOnMainSync {
                view = ComposeView(activity)
                activity.setContentView(view)
                view.setContent {
                    SelectionContainer {
                        BasicText(
                            text,
                            modifier = Modifier.width(120.dp).wordTap(layout, results::add),
                            onTextLayout = {
                                layout.value = it
                                ready.countDown()
                            },
                        )
                    }
                }
            }
            assertTrue(ready.await(2, TimeUnit.MINUTES))
            instrumentation.runOnMainSync {
                val measured = checkNotNull(layout.value)
                assertTrue(measured.lineCount >= 2)
                val point = measured.getBoundingBox(text.indexOf("uân")).center
                assertEquals(text.indexOf("xuân"), measured.wordAt(point))
                val time = SystemClock.uptimeMillis()
                for (delta in listOf(0L, 100L)) {
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(
                            time + delta,
                            time + delta + action * 20,
                            action,
                            point.x,
                            point.y,
                            0,
                        )
                        assertTrue("Touch rejected: $action", view.dispatchTouchEvent(event))
                        event.recycle()
                    }
                    assertEquals(if (delta == 0L) emptyList() else listOf(text.indexOf("xuân")), results)
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
