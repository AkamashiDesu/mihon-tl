package eu.kanade.tachiyomi.ui.novel

import eu.kanade.tachiyomi.ui.reader.translation.DialogueBlock
import eu.kanade.tachiyomi.ui.reader.translation.PageOverlay
import eu.kanade.tachiyomi.ui.reader.translation.PageTranslation
import eu.kanade.tachiyomi.ui.reader.translation.SavedPages
import eu.kanade.tachiyomi.ui.reader.translation.TextBox
import eu.kanade.tachiyomi.ui.reader.translation.cacheId
import eu.kanade.tachiyomi.ui.reader.translation.matchesImage
import eu.kanade.tachiyomi.ui.reader.translation.portableId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

class ReadingArchiveTest {
    private val id = "a".repeat(64)

    @Test
    fun stripsOriginalAndRejectsUnrelatedRecords() {
        val path = "comic/$id/1-$id.json"
        val pages = mapOf(0 to PageTranslation.Success("Hello", original = "原文"))
        val restored = Json.decodeFromString<SavedPages>(archiveRecord(path, Json.encodeToString(pages)))
        restored[0] shouldBe PageTranslation.Success("Hello")
        for (name in listOf("../$path", "novels/$id/book.json", "novels/$id/0.txt", "translation-settings")) {
            shouldThrow<IllegalArgumentException> { archiveRecord(name, "{}") }
        }
    }

    @Test
    fun remapsCorrectedBubblesWhenAnotherTitleTakesTheOldIds() {
        val manga = Manga.create().copy(id = 1, source = 9, url = "/manga")
        val chapter = Chapter.create().copy(id = 1, mangaId = 1, url = "/chapter")
        val other = manga.copy(url = "/other")
        val restored = manga.copy(id = 2)
        val next = chapter.copy(id = 2, mangaId = 2)
        val path = "comic/${chapter.portableId(manga)}/2-$id.json"
        val unrelated = mapOf(chapter.portableId(other) to chapter)
        comicTarget(path, unrelated) shouldBe null
        val library = unrelated + (next.portableId(restored) to next)
        comicTarget(path, library) shouldBe "translated-pages/${next.cacheId(2)}-$id.json"
        val corrected = DialogueBlock("Nguyễn", TextBox(4, 5, 32, 90))
        val overlay = PageOverlay(100, 200, listOf(corrected))
        val pages = mapOf(0 to PageTranslation.Success(""), 1 to PageTranslation.Success("Nguyễn", overlay = overlay))
        val result = Json.decodeFromString<SavedPages>(archiveRecord(path, Json.encodeToString(pages)))
        val imported = checkNotNull(result[1]?.overlay)
        imported.regions.single() shouldBe corrected
        imported.imported shouldBe true
        imported.matchesImage(100, 200) shouldBe true
        imported.matchesImage(200, 100) shouldBe false
        shouldThrow<IllegalArgumentException> { archiveRecord(path, Json.encodeToString(pages - 1)) }
    }

    @Test
    fun validatesProgressAndGlossaries() {
        archiveRecord("novels/$id/location", "[2,3]") shouldBe "[2,3]"
        shouldThrow<IllegalArgumentException> { archiveRecord("novels/$id/location", "[-1,3]") }
        val terms = NovelGlossary().put("林雪", "Lin Xue")
        val saved = archiveRecord("novels/$id/terms-en.json", Json.encodeToString(terms))
        Json.decodeFromString<NovelGlossary>(saved) shouldBe terms
    }
}
