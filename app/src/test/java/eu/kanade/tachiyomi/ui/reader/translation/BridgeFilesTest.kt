package eu.kanade.tachiyomi.ui.reader.translation

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class BridgeFilesTest {
    @Test
    fun numbersDetermineOrderAcrossFormatsAndGaps() {
        outputMap(setOf("0010.JPG", "0002.webp", "0001.png", ".nomedia"), 10) shouldBe
            mapOf(9 to "0010.JPG", 1 to "0002.webp", 0 to "0001.png")
        pageStem(99) shouldBe "0100"
    }

    @Test
    fun ambiguousOrUnexpectedResultsRequireReview() {
        for (name in listOf("0001.JPG", "1.jpg", "0000.png", "0003.jpg", "0002-result.png", "0002.exe", "a.png")) {
            shouldThrow<Exception> { outputMap(setOf("0001.png", name), 2) }
        }
    }

    @Test
    fun pendingRestartCannotClaimCompletion() {
        val job = BridgeJob(BatchChapter(5, 6), "chapter", "Some title", "dir")
        val page = BridgePage("source", 100, 200, 1024, "png")
        val pending = job.copy(pages = listOf(page, page), exported = 2, found = 2, hashes = listOf("first"))
        Json.decodeFromString<BridgeJob>(Json.encodeToString(pending)).complete shouldBe false
        job.complete shouldBe false
        job.copy(pages = listOf(page), exported = 1, found = 1, hashes = listOf("return")).complete shouldBe true
    }
}
