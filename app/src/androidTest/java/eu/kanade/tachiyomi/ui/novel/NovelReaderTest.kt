package eu.kanade.tachiyomi.ui.novel

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mihon.app.di.appGraph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

class NovelReaderTest {
    @Test
    fun restoreMissingRecordsAndKeepNewerGlossary() = runTest(timeout = 4.minutes) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val shelf = NovelShelf(context)
        val source = File(context.cacheDir, "novel-${UUID.randomUUID()}.txt")
        val backup = File(context.cacheDir, "${source.name}.ink")
        source.writeText("Chapter 1\n${source.name}\nBonjour")
        val book = shelf.importBook(Uri.fromFile(source))
        try {
            val profile = "a".repeat(64)
            val archive = ReadingArchive(context, shelf)
            val uri = Uri.fromFile(backup)
            shelf.save(book, 0, profile, mapOf(1 to "Hello"))
            shelf.remember(book, 0, 1)
            shelf.saveGlossary(book, "en", NovelGlossary().put("Bonjour", "Hello"))
            assertTrue(archive.export(uri) >= 3)
            shelf.remove(book)
            val changed = File(context.cacheDir, "other-${source.name}")
            changed.writeText(source.readText() + "!")
            val other = shelf.importBook(Uri.fromFile(changed))
            try {
                assertTrue(other.id != book.id)
                val restored = archive.restore(uri)
                assertTrue(archive.skipped >= 3 && restored >= 0)
                assertTrue(shelf.cached(other, 0, profile).isEmpty())
                assertEquals(0, shelf.paragraph(other))
            } finally {
                shelf.remove(other)
                changed.delete()
            }
            assertEquals(book, shelf.importBook(Uri.fromFile(source)))
            val newer = NovelGlossary().put("Bonjour", "Hi")
            shelf.saveGlossary(book, "en", newer)
            assertTrue(archive.restore(uri) >= 2)
            assertEquals(1, shelf.paragraph(book))
            assertEquals(newer, shelf.glossary(book, "en"))
            assertEquals("Hello", shelf.cached(book, 0, profile)[1])
        } finally {
            shelf.remove(book)
            source.delete()
            backup.delete()
        }
    }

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
                assertEquals("A new path opened.", reader.nextForSpeech()?.get(1))
                assertEquals(null, reader.nextForSpeech())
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
                val settings = context.appGraph.translationSettings
                val previous = settings.novel.value ?: TranslationOptions()
                try {
                    assertTrue(settings.save(options, forNovel = true))
                    val queue = reader.queue.jobs
                    val chapters = book.sections.indices.map { NovelSection(book.id, it) }
                    reader.enqueue(chapters + chapters, options)
                    val finished = withTimeout(3.minutes) {
                        queue.batch.first { batch ->
                            // A previous run can already have two completed sections before enqueue runs.
                            val current = reader.queue.latest.value?.section == chapters.last()
                            batch.paused != null || (current && batch.pending.isEmpty() && batch.completed == 2)
                        }
                    }
                    assertEquals(finished.toString(), null, finished.paused)
                    assertEquals(100, finished.percent(null))
                    for (index in book.sections.indices) {
                        val lines = shelf.lines(book, index)
                        val cached = shelf.cached(book, index, options.novelProfile())
                        assertEquals(lines, cached.toSortedMap().values.toList())
                    }
                    reader.open(book)
                    settle()
                    assertEquals(1, reader.current)
                    assertEquals(reader.lines.size, reader.translated.size)
                    reader.close()
                } finally {
                    assertTrue(settings.save(previous, forNovel = true))
                }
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
