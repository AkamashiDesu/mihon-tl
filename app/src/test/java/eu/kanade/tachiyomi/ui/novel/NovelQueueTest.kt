package eu.kanade.tachiyomi.ui.novel

import eu.kanade.tachiyomi.ui.reader.translation.Batch
import eu.kanade.tachiyomi.ui.reader.translation.BatchPause
import eu.kanade.tachiyomi.ui.reader.translation.BatchProgress
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class NovelQueueTest {
    private val book = Novel("a", "One", "", "en", List(60) { it.toString() })

    @Test
    fun upcomingSectionsStopAtTheEndAndSkipCurrent() {
        book.sectionsAhead(3, 0) shouldBe emptyList()
        book.sectionsAhead(56, 10).map { it.index } shouldBe listOf(57, 58, 59)
        book.sectionsAhead(59, 5) shouldBe emptyList()
        book.sectionsAhead(0, 100).size shouldBe 50
    }

    @Test
    fun overlappingBatchesPreserveOrderAndPauseAcrossRestarts() {
        val first = book.sectionsAhead(0, 3)
        val second = book.copy(id = "b").sectionsAhead(0, 2)
        val batch = Batch<NovelSection>().append(first, "key").copy(paused = BatchPause.USER)
            .append(first.takeLast(1) + second, "key")
        val restored = Json.decodeFromString<Batch<NovelSection>>(Json.encodeToString(batch))
        restored.pending shouldBe first + second
        restored.paused shouldBe BatchPause.USER
        val resumed = restored.advance(success = true)
        resumed.percent(BatchProgress("One", 3, 6)) shouldBe 30
        resumed.advance(success = false).pending shouldBe first.takeLast(1) + second
    }

    @Test
    fun switchingBetweenForegroundAndQueueReusesSavedPassages() {
        val options = TranslationOptions(ahead = 5, paragraphs = 3)
        options.novelProfile() shouldBe options.copy(mode = TranslationMode.CHAPTER, ahead = 0).novelProfile()
        options.novelProfile() shouldNotBe options.copy(target = "vi").novelProfile()
    }
}
