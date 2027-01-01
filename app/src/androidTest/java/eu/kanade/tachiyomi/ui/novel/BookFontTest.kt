package eu.kanade.tachiyomi.ui.novel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration.Companion.minutes

class BookFontTest {
    @Test
    fun renderPackagedFace() = runTest(timeout = 3.minutes) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val shelf = NovelShelf(context)
        val input = File.createTempFile("fixture", ".epub", context.cacheDir)
        val font = File("/system/fonts/DroidSansMono.ttf").takeIf { it.isFile }
            ?: File("/system/fonts/CutiveMono.ttf")
        ZipOutputStream(input.outputStream()).use { zip ->
            fun add(path: String, body: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            add("META-INF/container.xml", """<container><rootfile full-path="O/book.opf"/></container>""")
            add(
                "O/book.opf",
                """<package><manifest>
                <item id="one" media-type="application/xhtml+xml" href="page.xhtml"/>
                <item id="face" media-type="font/ttf" href="font.ttf"/>
                <item id="css" media-type="text/css" href="style/text.css"/>
                </manifest><spine><itemref idref="one"/></spine></package>""",
            )
            add("O/page.xhtml", "<html><body><p>Wide iii</p></body></html>")
            add("O/style/text.css", "@font-face{font-family:Test;src:url('../font.ttf')}body{font-family:Test}")
            zip.putNextEntry(ZipEntry("O/font.ttf"))
            font.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        val book = shelf.importBook(Uri.fromFile(input))
        try {
            val face = shelf.typeface(book)
            assertNotNull(face)
            val paint = Paint().apply {
                typeface = face
                textSize = 36f
            }
            assertEquals(paint.measureText("iii"), paint.measureText("WWW"), 1f)
            val bitmap = createBitmap(240, 80)
            bitmap.eraseColor(Color.WHITE)
            Canvas(bitmap).drawText(shelf.lines(book, 0).first(), 5f, 60f, paint)
            assertTrue((0 until 240).any { x -> (0 until 80).any { bitmap.getPixel(x, it) == Color.BLACK } })
        } finally {
            shelf.remove(book)
            input.delete()
        }
    }
}
