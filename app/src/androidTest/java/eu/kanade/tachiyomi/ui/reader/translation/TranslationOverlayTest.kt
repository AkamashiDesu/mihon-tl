package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.TranslationOverlay
import eu.kanade.tachiyomi.ui.reader.viewer.pager.SimplePagedSettings
import eu.kanade.tachiyomi.ui.reader.viewer.typeset
import kotlinx.coroutines.test.runTest
import mihon.app.di.appGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomi.domain.chapter.model.Chapter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.time.Duration.Companion.minutes

class TranslationOverlayTest {
    private val settings = SimplePagedSettings(false, false, false, false)
    private val region = DialogueBlock("Hello world", TextBox(110, 10, 190, 70))
    private val page = PageOverlay(200, 100, listOf(region))

    @Test
    fun autoDistinguishesWeightAndNarrowLettering() {
        val bitmap = createBitmap(120, 60)
        bitmap.eraseColor(Color.WHITE)
        val canvas = Canvas(bitmap)
        val black = Paint()
        val block = DialogueBlock("ABC", TextBox(10, 10, 110, 50))
        canvas.drawRect(15f, 15f, 105f, 20f, black)
        assertEquals(ComicFont.REGULAR, bitmap.letteringArea(block).style)
        canvas.drawRect(15f, 15f, 105f, 40f, black)
        assertEquals(ComicFont.BOLD, bitmap.letteringArea(block).style)
        assertEquals(ComicFont.CONDENSED, bitmap.letteringArea(block.copy(text = "ABCDEFGH")).style)
    }

    @Test
    fun verticalColumnUsesClearMiddleOfOvalAndKeepsAllLines() {
        val bitmap = createBitmap(200, 240)
        bitmap.eraseColor(Color.BLUE)
        val canvas = Canvas(bitmap)
        canvas.drawOval(10f, 5f, 190f, 235f, Paint().apply { color = Color.WHITE })
        canvas.drawRect(96f, 15f, 104f, 225f, Paint())
        val original = DialogueBlock("日本語", TextBox(90, 12, 110, 228))
        val translated = bitmap.letteringArea(original).copy(text = "Unbelievable! Nguyễn… Really?!")
        val cached = original.copy(text = "Nguyễn\nUncharacteristically long!", style = ComicFont.BOLD)
        val restored = PageOverlay(200, 240, listOf(cached)).refit(bitmap).regions.single()
        assertEquals(cached, restored.copy(lettering = null))
        assertTrue(checkNotNull(restored.lettering).width > cached.box.width)
        val area = checkNotNull(translated.lettering)
        assertTrue(area.width > 100 && area.height < original.box.height)
        assertTrue(area.left > 10 && area.right < 190)
        for (style in ComicFont.entries) {
            val (layout, _) = translated.typeset(style)
            assertEquals(translated.text.length, layout.getLineEnd(layout.lineCount - 1))
            assertTrue((0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 })
        }
        val overlay = PageOverlay(200, 240, listOf(translated))
        TranslationOverlay(overlay, settings, leftFirst = false, strip = false).draw(canvas, 200f, 240f)
        assertEquals(Color.BLUE, bitmap.getPixel(8, 120))
        assertEquals(Color.WHITE, bitmap.getPixel(100, 17))
        assertTrue(
            (area.left until 90).any { x ->
                (area.top until area.bottom).any { y ->
                    bitmap.getPixel(x, y) == Color.BLACK
                }
            },
        )
    }

    @Test
    fun overlaysFollowZoomAndLeaveArtworkOutsideTheTextUntouched() {
        val bitmap = createBitmap(400, 200)
        bitmap.eraseColor(Color.BLUE)
        val canvas = Canvas(bitmap)
        canvas.translate(-40f, 5f)
        canvas.scale(2f, 2f)
        TranslationOverlay(page, settings, leftFirst = false, strip = false).draw(canvas, 200f, 100f)
        assertEquals(Color.BLUE, bitmap.getPixel(179, 70))
        assertEquals(Color.BLUE, bitmap.getPixel(341, 70))
        assertEquals(Color.WHITE, bitmap.getPixel(182, 70))
        assertTrue((190..330).any { x -> (35..135).any { y -> bitmap.getPixel(x, y) == Color.BLACK } })
    }

    @Test
    fun splitSpreadsPlaceTheRightHalfOnTopUnlessInverted() {
        val split = settings.copy(dualPageSplit = true)
        val bitmap = createBitmap(100, 200)
        for (invert in listOf(false, true)) {
            bitmap.eraseColor(Color.BLUE)
            val overlay = TranslationOverlay(page, split.copy(dualPageInvert = invert), leftFirst = false, strip = true)
            overlay.draw(Canvas(bitmap), 100f, 200f)
            assertEquals(if (invert) Color.BLUE else Color.WHITE, bitmap.getPixel(11, 40))
            assertEquals(if (invert) Color.WHITE else Color.BLUE, bitmap.getPixel(11, 140))
        }
    }

    @Test
    fun bundledOcrRecognizesPrintedDialogueWithoutDownloadingATranslationModel() = runTest(timeout = 8.minutes) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = createBitmap(600, 240)
        bitmap.eraseColor(Color.WHITE)
        Canvas(bitmap).drawText("HELLO WORLD", 45f, 125f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f })
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val page = ReaderPage(0, stream = { bytes.inputStream() }).apply {
            chapter = ReaderChapter(Chapter.create())
            status = Page.State.Ready
        }
        page.chapter.pageLoader = object : PageLoader() {
            override var isLocal = true
            override suspend fun getPages() = listOf(page)
        }
        val options = TranslationOptions(source = "en", target = "en", highDetail = true)
        page.chapter.state = ReaderChapter.State.Loaded(listOf(page))
        val store = TranslationStore(File(context.cacheDir, "test-batch-ocr"))
        assertTrue(store.clear())
        try {
            MangaTranslator(options, context.appGraph.translationSettings, "en").use { translator ->
                translateBatchChapter(page.chapter, options.profile(), store, translator) { _, _ -> }
            }
            val result = store.load(page.chapter, options.profile()).getValue(0)
            assertTrue(result.toString(), "HELLO" in result.original)
        } finally {
            assertTrue(store.clear())
        }
    }
}
