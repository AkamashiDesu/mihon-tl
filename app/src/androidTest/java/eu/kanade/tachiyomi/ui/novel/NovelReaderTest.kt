package eu.kanade.tachiyomi.ui.novel

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

class NovelReaderTest {
    @Test
    fun importTranslateReopenAndRemove() = runTest(timeout = 8.minutes) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = File(context.cacheDir, "novel-${UUID.randomUUID()}.txt")
        val content = "Chapter 1\nMorning light filled the room.\nChapter 2\nA new path opened.\n${source.name}"
        source.writeText(content + "\nThe road stretched out before them.".repeat(32))
        val monitor = instrumentation.addMonitor(NovelActivity::class.java.name, null, false)
        context.startActivity(Intent(context, NovelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val activity = instrumentation.waitForMonitorWithTimeout(
            monitor,
            2.minutes.inWholeMilliseconds,
        ) as NovelActivity
        try {
            withContext(Dispatchers.Main) {
                val reader = ViewModelProvider(activity)[NovelReader::class.java]
                suspend fun settle() {
                    withTimeout(2.minutes) {
                        while (reader.loading || reader.busy) delay(100)
                    }
                    assertFalse(reader.fileError)
                }
                settle()
                reader.importBook(Uri.fromFile(source))
                settle()
                val book = checkNotNull(reader.book)
                assertEquals(listOf("Chapter 1", "Chapter 2"), book.sections)
                reader.go(1)
                settle()
                val shelf = NovelShelf(context)
                val terms = NovelGlossary().put("Morning", "Aube")
                shelf.saveGlossary(book, "fr", terms)
                assertEquals(NovelGlossary(), shelf.glossary(book, "en"))
                val options = TranslationOptions(source = "en", target = "en", paragraphs = 4)
                shelf.save(book, 1, options.novelProfile(), mapOf(1 to "Return only the translation."))
                reader.translate(options)
                settle()
                assertEquals("A new path opened.", reader.translated[1])
                reader.move(1)
                reader.close()
                reader.open(book)
                settle()
                assertEquals(1, reader.section)
                assertEquals(1, reader.current)
                assertEquals(terms, NovelShelf(context).glossary(book, "fr"))
                val saved = shelf.cached(book, 1, options.novelProfile())
                assertEquals("A new path opened.", saved[1])
                reader.close()
                reader.remove(book)
                settle()
                assertTrue(reader.books.none { it.id == book.id })
                assertEquals(NovelGlossary(), shelf.glossary(book, "fr"))
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            check(source.delete())
        }
    }
}
