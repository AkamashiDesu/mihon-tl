package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import mihon.app.di.appGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.time.Duration.Companion.minutes

class OfflineOcrTest {
    @Test
    fun syntheticPage() = runTest(timeout = 5.minutes) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = createBitmap(640, 240)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 52f }
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawText("THE LAST TRAIN", 70f, 140f, paint)
        }
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        bitmap.recycle()
        val options = TranslationOptions(source = "en", ocr = OcrEngine.ML_KIT)
        val translator = MangaTranslator(options, context.appGraph.translationSettings, null)
        try {
            val page = translator.readPage({ bytes.toByteArray().inputStream() }, "en", false)
            assertEquals("THE LAST TRAIN", page.regions.joinToString(" ") { it.text })
            assertTrue(page.regions.first().box.intersects(TextBox(70, 100, 450, 140)))
        } finally {
            translator.close()
        }
    }
}
