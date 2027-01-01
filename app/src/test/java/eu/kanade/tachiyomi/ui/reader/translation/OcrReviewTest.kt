package eu.kanade.tachiyomi.ui.reader.translation

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class OcrReviewTest {
    private val original = DialogueBlock("heilo 2!", TextBox(2, 3, 100, 34))

    @Test
    fun acceptOnlyObservedSpellingAndRetainOriginal() {
        val corrected = consensus(original, "hello 2!", "hello 2!")
        corrected.box shouldBe original.box
        corrected.firstReading shouldBe original.text
        approvedReading(corrected, "B").text shouldBe "hello 2!"
        for (answer in listOf(null, "A", "B\nextra", "hello 2!", "B.")) {
            approvedReading(corrected, answer).text shouldBe original.text
        }
        consensus(original, "hello 2!", null) shouldBe original
        for (text in listOf("heilo 3!", "heilo 2?", "h青ilo 2!", "heilo 2!\nmore", "Hello 2!")) {
            consensus(original, text, text) shouldBe original
        }
        consensus(original.copy(text = "学�へ"), "学校へ", "学校へ").text shouldBe "学校へ"
    }

    @Test
    fun parseVerticalGeometryAndRejectFailedResponses() {
        val body = """{"IsErroredOnProcessing":false,"ParsedResults":[{"FileParseExitCode":1,
            "TextOverlay":{"Lines":[{"LineText":"日本","Words":[
            {"Left":40,"Top":6,"Width":12,"Height":14},{"Left":39,"Top":21,"Width":13,"Height":15}]}]}}]}"""
        readSpace(body) shouldBe listOf(DialogueBlock("日本", TextBox(39, 6, 52, 36)))
        for (bad in listOf("{}", body.replace("false", "true"), body.replace("39", "-5"))) {
            shouldThrow<EngineFailure> { readSpace(bad) }.reason shouldBe TranslationProblem.OCR_SERVICE
        }
    }

    @Test
    fun readWordOnlyResponses() {
        val body = """{"IsErroredOnProcessing":false,"ParsedResults":[{"FileParseExitCode":"1",
            "TextOverlay":{"Lines":[{"Words":[
            {"WordText":"明","Left":10,"Top":5,"Width":8,"Height":10},
            {"WordText":"日","Left":20,"Top":5,"Width":8,"Height":10}]}]}}]}"""
        readSpace(body).single() shouldBe DialogueBlock("明日", TextBox(10, 5, 28, 15))
    }

    @Test
    fun enforceBudgetAndKeepKeysOutOfProfilesAndUrls() {
        val budget = UploadBudget()
        repeat(10) { minute ->
            repeat(10) { budget.reserve(minute * 60_000L) }
            shouldThrow<EngineFailure> { budget.reserve(minute * 60_000L) }
        }
        shouldThrow<EngineFailure> { budget.reserve(61 * 60_000L) }
        budget.reserve(86_400_000)
        val options = TranslationOptions(ocr = OcrEngine.OCR_SPACE)
        options.profile() shouldBe options.copy(spaceKey = "fixture").profile()
        spaceRequest(byteArrayOf(1), "fixture").url.toString() shouldBe "https://api.ocr.space/parse/image"
        shouldThrow<EngineFailure> { spaceRequest(ByteArray(1_000_001), "fixture") }
        shouldThrow<EngineFailure> { spaceRequest(ByteArray(1), "") }
    }
}
