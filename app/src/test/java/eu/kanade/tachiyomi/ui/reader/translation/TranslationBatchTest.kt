package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.File

class TranslationBatchTest {
    @Test
    fun constraintsSurviveRestartAndOldQueuesRemainUnrestricted() {
        val old = Json.decodeFromString<TranslationBatch>("""{"pending":[{"mangaId":1,"chapterId":2}]}""")
        old.recovered() shouldBe old
        old.copy(remotePending = true).recovered().paused shouldBe BatchPause.INTERRUPTED
        old.copy(remotePending = true).advance(true).remotePending shouldBe false
        old.wifiOnly shouldBe false
        old.chargingOnly shouldBe false
        val paused = old.copy(wifiOnly = true, chargingOnly = true, paused = BatchPause.ENGINE)
        val restored = Json.decodeFromString<TranslationBatch>(Json.encodeToString(paused))
        restored.append(old.pending, old.profile) shouldBe paused
    }

    @Test
    fun `progress counts finished chapters plus the fraction of the current chapter`() {
        val items = listOf(BatchChapter(1, 2), BatchChapter(1, 3))
        val batch = TranslationBatch(pending = items)
        val half = BatchProgress("private title", 5, 10)
        TranslationBatch().percent(null) shouldBe 0
        batch.percent(BatchProgress("downloading")) shouldBe 0
        batch.percent(half) shouldBe 25
        val next = batch.advance(success = true)
        next.percent(null) shouldBe 50
        next.percent(half) shouldBe 75
        next.percent(half.copy(page = 10)) shouldBe 99
        next.advance(success = true).percent(null) shouldBe 100
        batch.advance(success = false).percent(half) shouldBe 50
    }

    @Test
    fun `reader progress stays visible between chapter pages and hides on pause or completion`() {
        val state = TranslationState(1, null, 0, 0, 0, false)
        state.working shouldBe true
        val page = state.copy(result = PageTranslation.Success("ok"), completed = 1)
        page.working shouldBe false
        val chapter = page.copy(total = 5)
        chapter.working shouldBe true
        chapter.copy(paused = true).working shouldBe false
        chapter.copy(completed = 5).working shouldBe false
    }

    private val manga = Manga.create().copy(id = 7)
    private val chapters = (1L..12L).map {
        Chapter.create().copy(id = it, mangaId = manga.id, sourceOrder = 12 - it)
    }

    private fun book(id: Long) = ReaderChapter(chapters.first { it.id == id }).apply {
        state = ReaderChapter.State.Loaded(List(3) { ReaderPage(it).also { page -> page.chapter = this } })
    }

    @Test
    fun `lookahead uses reader order and stops at the end`() {
        val books = chapters.map(::ReaderChapter)
        chaptersAhead(books, books[2], 3).map { it.chapterId } shouldBe listOf(4L, 5L, 6L)
        chaptersAhead(books, books[0], 10).size shouldBe 10
        chaptersAhead(books, books[10], 50).single() shouldBe BatchChapter(7, 12)
        chaptersAhead(books, books.last(), 3) shouldBe emptyList()
        chaptersAhead(books, books[0], 0) shouldBe emptyList()
        chaptersAhead(books, ReaderChapter(Chapter.create()), 5) shouldBe emptyList()
    }

    @Test
    fun `multiple titles and selected chapters retain order without duplicate overlapping requests`() {
        val selected = chaptersForBatch(manga, listOf(chapters[5], chapters[2]))
        selected.map { it.chapterId } shouldBe listOf(3L, 6L)
        val whole = chaptersForBatch(manga, chapters.reversed())
        whole.map { it.chapterId } shouldBe chapters.map { it.id }
        val next = BatchChapter(8, 13)
        val batch = TranslationBatch().append(whole, "en").append(selected + next, "en")
        batch.pending shouldBe whole + next
        val paused = batch.advance(true).copy(paused = BatchPause.USER)
        val restored = Json.decodeFromString<TranslationBatch>(Json.encodeToString(paused))
        restored shouldBe paused
        restored.advance(false).completed shouldBe 1
        restored.advance(false).pending.first().chapterId shouldBe 3L
        shouldThrow<IllegalArgumentException> { batch.append(selected, "fr") }
    }

    @Test
    fun `cache distinguishes output settings but ignores viewing mode and keys`() {
        val options = TranslationOptions(primary = Provider.DEEPL)
        options.profile() shouldBe options.copy(
            comicFont = ComicFont.SERIF,
            mode = TranslationMode.CHAPTER,
            ahead = 10,
            wifiOnly = true,
            chargingOnly = true,
            visionKey = "private",
            servers = mapOf(Provider.DEEPL to TranslationServer(token = "private")),
        ).profile()
        options.profile() shouldNotBe options.copy(target = "vi").profile()
        options.profile() shouldNotBe options.copy(layout = ComicLayout.VERTICAL).profile()
        options.profile() shouldNotBe options.copy(ocr = OcrEngine.TESSERACT).profile()
    }

    @Test
    fun `an interrupted chapter resumes at the first missing page and keeps overlays`(@TempDir dir: File) = runTest {
        val store = TranslationStore(dir)
        val calls = mutableListOf<Int>()
        val overlay = PageOverlay(90, 150, listOf(DialogueBlock("hello", TextBox(3, 4, 25, 15))))
        val translator = object : PageTranslator {
            override suspend fun translate(page: ReaderPage): PageTranslation {
                calls += page.index
                if (calls.size == 2) throw EngineFailure(TranslationProblem.LIMIT)
                return PageTranslation.Success("hello", overlay = overlay)
            }
            override fun close() = Unit
        }
        shouldThrow<EngineFailure> {
            translateBatchChapter(book(1), "en", store, translator) { _, _ -> }
        }
        val reopened = TranslationStore(dir)
        reopened.load(book(1), "en").keys shouldBe setOf(0)
        translateBatchChapter(book(1), "en", reopened, translator) { _, _ -> }
        calls shouldBe listOf(0, 1, 1, 2)
        reopened.load(book(1), "en").getValue(2).overlay shouldBe overlay
        reopened.load(book(1), "vi") shouldBe emptyMap()
        reopened.load(book(2), "en") shouldBe emptyMap()
        reopened.clear() shouldBe true
        reopened.load(book(1), "en") shouldBe emptyMap()
    }

    @Test
    fun `saved chapters open offline and only explicit reading mode schedules ahead`() = runTest {
        val pages = book(1).pages!!
        val saved = pages.associate { it.index to PageTranslation.Success("saved ${it.index}") }
        val scheduled = mutableListOf<Long>()
        val reader = ReaderTranslation(
            this,
            loadSaved = { _, _ -> saved },
            onReading = { chapter, _ -> scheduled += chapter.chapter.id },
        ) { error("Unexpected engine request") }
        reader.select(pages.first())
        yield()
        reader.select(pages[1])
        reader.state.value?.result shouldBe saved[1]
        reader.stop()
        reader.select(pages.last())
        yield()
        reader.state.value shouldBe null
        scheduled shouldBe emptyList()
        reader.start(pages.first(), TranslationOptions(mode = TranslationMode.PAGE, ahead = 5))
        yield()
        reader.state.value?.completed shouldBe 1
        scheduled shouldBe emptyList()
        reader.start(pages.first(), TranslationOptions(ahead = 5))
        yield()
        reader.select(pages[1])
        reader.select(book(2).pages!!.first())
        yield()
        scheduled shouldBe listOf(1L, 2L)
        reader.state.value?.result shouldBe saved[0]
    }
}
