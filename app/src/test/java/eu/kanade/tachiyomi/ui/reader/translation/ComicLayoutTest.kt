package eu.kanade.tachiyomi.ui.reader.translation

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class ComicLayoutTest {
    @Test
    fun `individual vertical characters form columns before joining right to left`() {
        val characters = listOf(
            DialogueBlock("界", TextBox(5, 29, 25, 49)),
            DialogueBlock("你", TextBox(30, 7, 50, 27)),
            DialogueBlock("世", TextBox(5, 5, 25, 25)),
            DialogueBlock("好", TextBox(30, 31, 50, 51)),
        )
        groupLines(characters, ComicLayout.VERTICAL, "zh").single().text shouldBe "你好世界"
    }

    @Test
    fun `vertical Chinese uses rightmost column first and keeps distant bubbles separate`() {
        val lines = listOf(
            DialogueBlock("世界", TextBox(45, 10, 65, 80)),
            DialogueBlock("你好", TextBox(70, 12, 90, 82)),
            DialogueBlock("再见", TextBox(5, 10, 25, 80)),
        )
        val groups = groupLines(lines, ComicLayout.VERTICAL, "zh")
        val ordered = readingOrder(groups, "zh", ComicLayout.VERTICAL)
        ordered.first() shouldBe DialogueBlock("你好世界", TextBox(45, 10, 90, 82))
        ordered.last() shouldBe lines.last()
        ordered.size shouldBe 2
    }

    @Test
    fun `horizontal lines merge top to bottom without merging nearby columns`() {
        val lines = listOf(
            DialogueBlock("again", TextBox(10, 31, 90, 50)),
            DialogueBlock("Hello", TextBox(5, 8, 95, 29)),
            DialogueBlock("Goodbye", TextBox(105, 8, 170, 30)),
        )
        val groups = groupLines(lines, ComicLayout.HORIZONTAL, "en")
        groups.first() shouldBe DialogueBlock("Hello again", TextBox(5, 8, 95, 50))
        groups.last() shouldBe lines.last()
    }

    @Test
    fun `a provider adding paragraph breaks cannot shift the next overlay`() = runTest {
        val first = DialogueBlock("A", TextBox(1, 2, 3, 4), 42)
        val second = DialogueBlock("B", TextBox(10, 11, 12, 13))
        val translated = translateRegions(listOf(first, second)) { if (it == "A") "1\n\n2" else "3" }
        translated shouldBe listOf(first.copy(text = "1\n\n2"), second.copy(text = "3"))
    }

    @Test
    fun `sampled and enlarged tiles map back to original coordinates`() {
        val tile = TextBox(200, 400, 400, 800)
        val expected = TextBox(220, 440, 300, 600)
        TextBox(10, 20, 50, 100).toPage(tile, 100, 200) shouldBe expected
        TextBox(40, 80, 200, 400).toPage(tile, 400, 800) shouldBe expected
        val areas = tiles(4050, 12700).toList()
        areas.all { (area, _) -> area.width * area.height <= 5_000_000 } shouldBe true
        areas.sumOf { (_, core) -> core.width * core.height } shouldBe 4050 * 12700
        TextBox(-5, 7, 10, 300).clipped(200, 200) shouldBe TextBox(0, 7, 10, 200)
        TextBox(250, 7, 260, 30).clipped(200, 200) shouldBe null
    }

    @Test
    fun `old preferences keep images offline and explicit source overrides presets`() {
        val old = Json.decodeFromString<TranslationOptions>("""{"target":"vi"}""")
        old.ocr shouldBe OcrEngine.ML_KIT
        val preset = old.copy(layout = ComicLayout.MANHUA, ocr = OcrEngine.TESSERACT, highDetail = true)
        preset.ocrLanguage shouldBe "zh"
        preset.copy(source = "ja").ocrLanguage shouldBe "ja"
        tessLanguage("zh", true) shouldBe "chi_sim_vert"
        tessLanguage("ja", true) shouldBe "jpn_vert"
        tessLanguage("ja", false) shouldBe "jpn"
        Json.decodeFromString<TranslationOptions>(Json.encodeToString(preset)) shouldBe preset
    }

    @Test
    fun `vision handles omitted zero coordinates and detects quota errors`() {
        val request = visionRequest("data", "ja", "private")
        request.url.host shouldBe "vision.googleapis.com"
        request.url.query shouldBe null
        request.header("X-Goog-Api-Key") shouldBe "private"
        val box = """{"vertices":[{},{"x":80},{"x":80,"y":30},{"y":30}]}"""
        val word = """{"symbols":[{"text":"A","property":{"detectedBreak":{"type":"SPACE"}}},{"text":"B"}]}"""
        val paragraph = """{"boundingBox":$box,"words":[$word]}"""
        val page = """{"blocks":[{"paragraphs":[$paragraph]}]}"""
        val response = """{"responses":[{"fullTextAnnotation":{"pages":[$page]}}]}"""
        readVision(response).single() shouldBe DialogueBlock("A B", TextBox(0, 0, 80, 30))
        readVision("""{"responses":[{}]}""") shouldBe emptyList()
        val error = runCatching { readVision("""{"responses":[{"error":{"code":8}}]}""") }.exceptionOrNull()
        (error as EngineFailure).reason shouldBe TranslationProblem.LIMIT
    }
}
