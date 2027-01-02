package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.LinearLayout
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.ComposeView
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.presentation.reader.EditionSwitch
import eu.kanade.tachiyomi.ui.novel.NovelActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Test
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class EditionControlTest {
    @Test
    fun switchChangesPixelsInBothViewers() = runBlocking {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val monitor = runner.addMonitor(NovelActivity::class.java.name, null, false)
        context.startActivity(Intent(context, NovelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val activity = runner.waitForMonitorWithTimeout(monitor, 360_000) as NovelActivity
        runner.removeMonitor(monitor)
        fun fixture(color: Int): File {
            val file = File.createTempFile("edition", ".png", context.cacheDir)
            val bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            return file
        }
        val source = fixture(Color.RED)
        val result = fixture(Color.BLUE)
        try {
            for (strip in listOf(false, true)) {
                val chapter = ReaderChapter(Chapter.create())
                val page = ReaderPage(0) { source.inputStream() }
                page.chapter = chapter
                val pages = listOf(page)
                chapter.state = ReaderChapter.State.Loaded(pages)
                val editions = ReaderEditions(ReaderTranslation(this) { error("unexpected translation") })
                lateinit var image: ReaderPageImageView
                lateinit var control: ComposeView
                var ready = CountDownLatch(1)
                fun display() {
                    val buffer = checkNotNull(page.displayStream)().use { Buffer().readFrom(it) }
                    image.setImage(buffer, false, ReaderPageImageView.Config(0))
                }
                runner.runOnMainSync {
                    editions.select(page)
                    check(editions.showing.value == null)
                    editions.resolve(chapter, pages, listOf(result))
                    image = ReaderPageImageView(activity, isWebtoon = strip)
                    image.onImageLoaded = { ready.countDown() }
                    control = ComposeView(activity)
                    control.setContent {
                        MaterialTheme {
                            editions.showing.collectAsState().value?.let { translated ->
                                EditionSwitch(translated) {
                                    editions.switch()
                                    display()
                                }
                            }
                        }
                    }
                    activity.setContentView(
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(control, -1, -2)
                            addView(image, 240, 240)
                        },
                    )
                    display()
                }
                for (step in 0..2) {
                    if (step > 0) {
                        ready = CountDownLatch(1)
                        runner.runOnMainSync {
                            val x = control.width * if (step == 1) 0.35f else 0.65f
                            val now = SystemClock.uptimeMillis()
                            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                                val event = MotionEvent.obtain(now, now, action, x, control.height / 2f, 0)
                                control.dispatchTouchEvent(event)
                                event.recycle()
                            }
                        }
                    }
                    check(ready.await(180, TimeUnit.SECONDS)) { "Image timeout strip=$strip step=$step" }
                    runner.waitForIdleSync()
                    runner.runOnMainSync {
                        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
                        image.draw(Canvas(bitmap))
                        val pixel = bitmap.getPixel(120, 120)
                        bitmap.recycle()
                        check(pixel == if (step == 1) Color.RED else Color.BLUE) {
                            "Unexpected pixel $pixel strip=$strip step=$step"
                        }
                    }
                }
                runner.runOnMainSync { image.recycle() }
            }
        } finally {
            runner.runOnMainSync { activity.finish() }
            source.delete()
            result.delete()
        }
    }
}
