package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ReaderTranslationTest {
    @Test
    fun `rendered editions follow loaded chapter without starting translation`() = runTest {
        val pages = chapterPages()
        val book = pages.first().chapter
        val other = chapterPages()
        val files = pages.map { java.io.File(it.index.toString()) }
        val reader = ReaderTranslation(this) { error("unexpected translation") }
        val editions = ReaderEditions(reader)
        editions.select(pages[1])
        editions.resolve(book, pages, files.take(2))
        editions.showing.value shouldBe null
        editions.resolve(book, pages, files)
        editions.showing.value shouldBe true
        pages.map { it.renderedFile } shouldBe files
        editions.switch()
        editions.select(pages[2])
        editions.resolve(book, pages, files)
        editions.showing.value shouldBe false
        pages.all { it.renderedFile == null } shouldBe true
        editions.select(other.first())
        editions.resolve(book, pages, files)
        editions.showing.value shouldBe null
        editions.resolve(other.first().chapter, other, files)
        editions.showing.value shouldBe true
        editions.resolve(other.first().chapter, other, null)
        editions.showing.value shouldBe null
        editions.select(pages.first())
        editions.showing.value shouldBe false
        editions.switch()
        editions.showing.value shouldBe true
        yield()
        reader.state.value shouldBe null
    }

    @Test
    fun `late import supersedes cached text but respects manual choice`() = runTest {
        val pages = chapterPages()
        val block = DialogueBlock("Hello", TextBox(10, 10, 90, 50))
        val saved = PageTranslation.Success(block.text, overlay = PageOverlay(100, 200, listOf(block)))
        val reader = ReaderTranslation(this, loadSaved = { _, _ -> pages.associate { it.index to saved } }) {
            error("unexpected translation")
        }
        val editions = ReaderEditions(reader)
        editions.select(pages.first())
        yield()
        reader.overlays(pages.first()).first()?.regions?.single()?.text shouldBe "Hello"
        reader.toggleOriginal()
        editions.select(pages.last())
        editions.resolve(pages.first().chapter, pages, pages.map { java.io.File(it.index.toString()) })
        editions.showing.value shouldBe false
        editions.switch()
        reader.overlays(pages.last()).first() shouldBe null
        reader.state.value shouldBe null
    }

    @Test
    fun `feedback respects off and platform support`() {
        val modes = eu.kanade.presentation.reader.InkPulse.entries
        modes[0].effect(27) shouldBe null
        modes[1].effect(27) shouldBe android.view.HapticFeedbackConstants.KEYBOARD_TAP
        modes[2].effect(27) shouldBe android.view.HapticFeedbackConstants.CONTEXT_CLICK
        modes[2].effect(30) shouldBe android.view.HapticFeedbackConstants.CONFIRM
    }

    @Test
    fun `no saved edition offers nothing and verified images replace a displayed overlay`() = runTest {
        val pages = chapterPages()
        val block = DialogueBlock("Text", TextBox(10, 10, 90, 50))
        var cache = emptyMap<Int, PageTranslation.Success>()
        val reader = ReaderTranslation(this, loadSaved = { _, _ -> cache }) { error("unexpected translation") }
        val editions = ReaderEditions(reader)
        editions.select(pages.first())
        yield()
        editions.showing.value shouldBe null
        reader.state.value shouldBe null
        val saved = PageTranslation.Success(block.text, overlay = PageOverlay(100, 200, listOf(block)))
        cache = mapOf(0 to saved)
        reader.restoreAgain(pages.first())
        yield()
        reader.state.value shouldBe null
        cache = pages.associate { it.index to saved }
        reader.restoreAgain(pages.first())
        yield()
        reader.overlays(pages.first()).first()?.regions?.single()?.text shouldBe "Text"
        val files = pages.map { java.io.File(it.index.toString()) }
        editions.resolve(pages.first().chapter, pages, files)
        editions.showing.value shouldBe true
        reader.overlays(pages.first()).first() shouldBe null
        reader.state.value shouldBe null
        editions.switch()
        editions.select(pages.last())
        reader.restoreAgain(pages.last())
        yield()
        editions.showing.value shouldBe false
        reader.state.value shouldBe null
    }

    private fun chapterPages(): List<ReaderPage> {
        val book = ReaderChapter(Chapter.create())
        return List(3) { ReaderPage(it).apply { chapter = book } }.also {
            book.state = ReaderChapter.State.Loaded(it)
        }
    }

    private class FakeTranslator : PageTranslator {
        val calls = mutableListOf<ReaderPage>()
        var closed = false
        var respond: suspend (ReaderPage) -> PageTranslation = { PageTranslation.Success(it.number.toString()) }

        override suspend fun translate(page: ReaderPage): PageTranslation {
            calls += page
            return respond(page)
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `chapter overlays stay with each page and clear on original or stop`() = runTest {
        val pages = chapterPages()
        val fake = FakeTranslator()
        fake.respond = {
            val block = DialogueBlock("Page ${it.number}", TextBox(10, 10, 90, 50))
            PageTranslation.Success(block.text, overlay = PageOverlay(100, 200, listOf(block)))
        }
        val reader = ReaderTranslation(this) { fake }
        val first = reader.overlays(pages.first())
        reader.start(pages[1], TranslationOptions(mode = TranslationMode.CHAPTER))
        yield()
        first.first()?.regions?.single()?.text shouldBe "Page 1"
        reader.overlays(pages[2]).first()?.regions?.single()?.text shouldBe "Page 3"
        reader.overlays(chapterPages()[0]).first() shouldBe null
        reader.toggleOriginal()
        first.first() shouldBe null
        reader.select(pages[2])
        first.first() shouldBe null
        reader.toggleOriginal()
        first.first()?.regions?.single()?.text shouldBe "Page 1"
        reader.stop()
        first.first() shouldBe null
        fake.calls.size shouldBe 3
    }

    @Test
    fun `translations are off until requested and single page stops on navigation`() = runTest {
        val pages = chapterPages()
        val fake = FakeTranslator()
        val reader = ReaderTranslation(this) { fake }
        reader.select(pages.first())
        reader.state.value shouldBe null
        reader.start(pages.first(), TranslationOptions(mode = TranslationMode.PAGE))
        yield()
        reader.state.value?.result shouldBe PageTranslation.Success("1")
        reader.select(pages[1])
        reader.state.value shouldBe null
        fake.calls shouldBe listOf(pages[0])
    }

    @Test
    fun `batch prioritizes current page and only retries failures`() = runTest {
        val pages = chapterPages()
        val fake = FakeTranslator()
        val reader = ReaderTranslation(this) { fake }
        fake.respond = {
            if (it.number == 1) PageTranslation.LoadError else PageTranslation.Success("ok")
        }
        reader.start(pages[1], TranslationOptions(mode = TranslationMode.CHAPTER))
        yield()
        fake.calls shouldBe listOf(pages[1], pages[0], pages[2])
        reader.state.value?.failed shouldBe 1
        reader.state.value?.completed shouldBe 3
        reader.select(pages[0])
        reader.state.value?.result shouldBe PageTranslation.LoadError
        fake.respond = { PageTranslation.Success("retried") }
        reader.retry()
        yield()
        fake.calls.size shouldBe 4
        reader.state.value?.result shouldBe PageTranslation.Success("retried")
        reader.select(chapterPages().first())
        reader.state.value shouldBe null
    }

    @Test
    fun `reading reuses results only within the same chapter`() = runTest {
        val pages = chapterPages()
        val next = chapterPages().first()
        val fake = FakeTranslator()
        val reader = ReaderTranslation(this) { fake }
        reader.start(pages[0], TranslationOptions())
        yield()
        reader.select(pages[2])
        yield()
        reader.select(pages[0])
        reader.state.value?.result shouldBe PageTranslation.Success("1")
        reader.select(next)
        yield()
        fake.calls shouldBe listOf(pages[0], pages[2], next)
    }

    @Test
    fun `stopping during OCR releases the engine and discards pending work`() = runTest {
        val fake = FakeTranslator().apply { respond = { awaitCancellation() } }
        val reader = ReaderTranslation(this) { fake }
        reader.start(chapterPages().first(), TranslationOptions(mode = TranslationMode.CHAPTER))
        yield()
        reader.stop()
        yield()
        fake.closed shouldBe true
        fake.calls.size shouldBe 1
        reader.state.value shouldBe null
    }

    @Test
    fun `engine failure pauses batch and retry preserves successful pages`() = runTest {
        val pages = chapterPages()
        val fake = FakeTranslator()
        fake.respond = {
            check(it.index == 0)
            PageTranslation.Success("first")
        }
        val reader = ReaderTranslation(this) { fake }
        reader.start(pages.first(), TranslationOptions(mode = TranslationMode.CHAPTER))
        yield()
        reader.state.value?.paused shouldBe true
        reader.state.value?.result shouldBe PageTranslation.Success("first")
        fake.calls.size shouldBe 2
        reader.select(pages[2])
        reader.state.value?.result shouldBe PageTranslation.TranslationError
        fake.respond = { PageTranslation.Success("ok") }
        reader.retry()
        yield()
        fake.calls shouldBe listOf(pages[0], pages[1], pages[2], pages[1])
        reader.state.value?.failed shouldBe 0
    }

    @Test
    fun `cleartext is only available on the phone`() {
        val server = TranslationServer("http://127.0.0.1:8080/v1/chat/completions", "local", "")
        server.isValid() shouldBe true
        server.copy(endpoint = "https://api.example.org/v1/chat/completions").isValid() shouldBe true
        server.copy(endpoint = "http://localhost.example.org").isValid() shouldBe false
        server.copy(endpoint = "https://user:pass@example.org").isValid() shouldBe false
        server.copy(model = " ").isValid() shouldBe false
    }

    @Test
    fun `OCR bounds large page allocations`() {
        sampleSize(1200, 1600) shouldBe 1
        sampleSize(4000, 5000) shouldBe 2
        sampleSize(800, 30000) shouldBe 4
    }
}
