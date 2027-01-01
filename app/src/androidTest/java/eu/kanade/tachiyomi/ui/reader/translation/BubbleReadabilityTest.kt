package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.view.View
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.ui.reader.viewer.TranslationOverlay
import eu.kanade.tachiyomi.ui.reader.viewer.pager.SimplePagedSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BubbleReadabilityTest {
    private val settings = SimplePagedSettings(false, false, false, false)

    @Test
    fun fitSavedColumnAndExpandTightNeighbour() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val source = createBitmap(930, 1360)
        val ink = Paint().apply { color = Color.WHITE }
        source.eraseColor(Color.rgb(50, 80, 100))
        Canvas(source).apply {
            drawOval(30f, 940f, 220f, 1290f, ink)
            drawRect(650f, 950f, 720f, 1250f, ink)
            ink.color = Color.BLACK
            for (y in 1000..1220 step 32) drawRect(115f, y.toFloat(), 135f, y + 20f, ink)
        }
        val narrow = TextBox(108, 990, 142, 1240)
        val saved = DialogueBlock("Bring one more cup.", narrow, lettering = narrow)
        val dense = DialogueBlock("An unusually long answer with accents like Nguyễn.", TextBox(655, 965, 715, 1235))
        val page = PageOverlay(930, 1360, listOf(saved, dense)).refit(source)
        assertTrue(checkNotNull(page.regions.first().lettering).width >= 120)
        val overlay = TranslationOverlay(page, settings, leftFirst = true, strip = false)
        val screenshot = createBitmap(930, 1360)
        instrument.runOnMainSync {
            val reader = ReaderPageImageView(context)
            reader.setImage(BitmapDrawable(context.resources, source), ReaderPageImageView.Config(0))
            reader.translationOverlay = overlay
            reader.measure(
                View.MeasureSpec.makeMeasureSpec(930, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1360, View.MeasureSpec.EXACTLY),
            )
            reader.layout(0, 0, 930, 1360)
            reader.draw(Canvas(screenshot))
            reader.draw(Canvas(screenshot))
        }
        File(context.cacheDir, "synthetic-bubbles.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        assertEquals(dense.text, overlay.expandedText(685f, 1100f))
        assertNull(overlay.expandedText(400f, 1100f))
        assertEquals(Color.rgb(50, 80, 100), screenshot.getPixel(400, 1100))
        overlay.draw(Canvas(screenshot), 930f, 1360f, 22f)
        assertNull(overlay.expandedText(125f, 1100f))
        assertTrue((58..105).any { x -> (1020..1210).any { screenshot.getPixel(x, it) == Color.BLACK } })
    }

    @Test
    fun markerFollowsRotationAndZoom() {
        val region = DialogueBlock("This text needs extra room", TextBox(40, 10, 60, 70))
        val page = PageOverlay(200, 100, listOf(region))
        val canvas = Canvas(createBitmap(400, 400))
        val rotated = settings.copy(dualPageRotateToFit = true)
        val overlay = TranslationOverlay(page, rotated, leftFirst = true, strip = false)
        overlay.draw(canvas, 100f, 200f, 28f)
        assertEquals(region.text, overlay.expandedText(60f, 50f))
        overlay.draw(canvas, 200f, 400f, 28f)
        assertNull(overlay.expandedText(60f, 50f))
        assertEquals(region.text, overlay.expandedText(120f, 100f))
    }
}
