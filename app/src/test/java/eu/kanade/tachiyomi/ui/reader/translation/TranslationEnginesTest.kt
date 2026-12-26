package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException

class TranslationEnginesTest {
    @Test
    fun `reading order depends on the script and groups wrapped dialogue`() {
        val blocks = listOf(
            DialogueBlock("next", TextBox(80, 90, 120, 130)),
            DialogueBlock("left\nside", TextBox(0, 10, 75, 50)),
            DialogueBlock("right", TextBox(100, 12, 150, 48)),
        )
        fun order(language: String): List<String> {
            val grouped = groupLines(blocks, ComicLayout.AUTO, language)
            return readingOrder(grouped, language, ComicLayout.AUTO).map { it.text }
        }
        order("ja") shouldBe listOf("right", "leftside", "next")
        order("en") shouldBe listOf("left side", "right", "next")
        scriptLanguage("今日だよ") shouldBe "ja"
        scriptLanguage("이거?") shouldBe "ko"
        scriptLanguage("I see") shouldBe null
    }

    @Test
    fun `chunks preserve dialogue and never split unicode code points`() {
        dialogueChunks(listOf("a", "b", "c"), 4) shouldBe listOf("a\n\nb", "c")
        val line = "日本語😀".repeat(300)
        val chunks = dialogueChunks(listOf(line), 500)
        chunks.all { it.toByteArray().size <= 500 } shouldBe true
        chunks.joinToString("") { it.toByteArray().decodeToString() } shouldBe line
    }

    @Test
    fun `default engine is offline without any fallback`() = runTest {
        val calls = mutableListOf<Provider>()
        val error = runCatching {
            translateWithFallback(TranslationOptions()) {
                calls += it
                throw IOException()
            }
        }.exceptionOrNull()
        calls shouldBe listOf(Provider.ML_KIT)
        (error as EngineFailure).reason shouldBe TranslationProblem.NETWORK
    }

    @Test
    fun `empty translation falls back once and returns the actual engine`() = runTest {
        val options = TranslationOptions(fallback = Provider.GOOGLE)
        val calls = mutableListOf<Provider>()
        val result = translateWithFallback(options) {
            calls += it
            translateRegions(listOf(DialogueBlock("Hi", TextBox(0, 0, 30, 12)))) { _ ->
                if (it == Provider.GOOGLE) " Hello " else ""
            }
        }
        calls shouldBe listOf(Provider.ML_KIT, Provider.GOOGLE)
        result.first shouldBe Provider.GOOGLE
        result.second.single().text shouldBe "Hello"
    }

    @Test
    fun `cancellation does not send dialogue to fallback`() = runTest {
        val calls = mutableListOf<Provider>()
        val error = runCatching {
            translateWithFallback(TranslationOptions(fallback = Provider.GOOGLE)) {
                calls += it
                throw CancellationException()
            }
        }.exceptionOrNull()
        (error is CancellationException) shouldBe true
        calls shouldBe listOf(Provider.ML_KIT)
    }

    @Test
    fun `failed credentials quota and local failures have separate hints`() = runTest {
        suspend fun failure(provider: Provider, error: Exception): TranslationProblem {
            val result = runCatching {
                translateWithFallback(TranslationOptions(primary = provider)) { throw error }
            }
            return (result.exceptionOrNull() as EngineFailure).reason
        }
        failure(Provider.GEMINI, HttpException(403)) shouldBe TranslationProblem.KEY
        failure(Provider.DEEPL, HttpException(429)) shouldBe TranslationProblem.LIMIT
        failure(Provider.LOCAL, IllegalStateException()) shouldBe TranslationProblem.MODEL
    }

    @Test
    fun `settings for primary and fallback round trip independently`() {
        val config = TranslationOptions(primary = Provider.GEMINI, fallback = Provider.AZURE)
        config.configured(Provider.GEMINI) shouldBe false
        val keys = mapOf(
            Provider.GEMINI to config.config(Provider.GEMINI).copy(token = "one"),
            Provider.AZURE to TranslationServer(token = "two", region = "westus"),
        )
        val saved = config.copy(servers = keys)
        saved.configured(Provider.GEMINI) shouldBe true
        saved.configured(Provider.AZURE) shouldBe true
        saved.configured(Provider.OPEN_AI) shouldBe false
        saved.configured(Provider.LIBRE) shouldBe true
        saved.configured(Provider.LOCAL) shouldBe false
        Json.decodeFromString<TranslationOptions>(Json.encodeToString(saved)) shouldBe saved
    }

    @Test
    fun `providers use their own hosts and authentication`() {
        val config = TranslationServer("https://example.org/translate", "gemini-2.5-flash", "key:fx", "westus")
        fun request(engine: Provider) = config.requestFor(engine, "ja", "vi", "雨 & 雪")
        val google = request(Provider.GOOGLE)
        google.url.queryParameter("q") shouldBe "雨 & 雪"
        google.url.queryParameter("tl") shouldBe "vi"
        google.header("Authorization") shouldBe null
        request(Provider.MY_MEMORY).url.queryParameter("langpair") shouldBe "ja|vi"
        request(Provider.DEEPL).url.host shouldBe "api-free.deepl.com"
        request(Provider.DEEPL).header("Authorization") shouldBe "DeepL-Auth-Key key:fx"
        request(Provider.AZURE).header("Ocp-Apim-Subscription-Region") shouldBe "westus"
        request(Provider.GEMINI).header("x-goog-api-key") shouldBe "key:fx"
        request(Provider.GEMINI).url.encodedPath shouldBe "/v1beta/models/gemini-2.5-flash:generateContent"
        request(Provider.LIBRE).url.host shouldBe "example.org"
        request(Provider.OPEN_AI).header("Authorization") shouldBe "Bearer key:fx"
    }

    @Test
    fun `parses translations without leaking thought or error messages`() {
        readTranslation(Provider.GOOGLE, """[[["Hi "],["Joe"]]]""") shouldBe "Hi Joe"
        val memory = """{"responseData":{"translatedText":"Hi"},"responseStatus":200}"""
        readTranslation(Provider.MY_MEMORY, memory) shouldBe "Hi"
        runCatching { readTranslation(Provider.MY_MEMORY, memory.replace("200", "429")) }.isFailure shouldBe true
        readTranslation(Provider.LIBRE, """{"translatedText":"Hi"}""") shouldBe "Hi"
        readTranslation(Provider.DEEPL, """{"translations":[{"text":"Hi"}]}""") shouldBe "Hi"
        readTranslation(Provider.AZURE, """[{"translations":[{"text":"Hi"}]}]""") shouldBe "Hi"
        val parts = """[{"thought":true,"text":"Thinking"},{"text":"Hi"}]"""
        readTranslation(Provider.GEMINI, """{"candidates":[{"content":{"parts":$parts}}]}""") shouldBe "Hi"
    }

    @Test
    fun `recommendation accounts for architecture memory storage and partial downloads`() {
        val phone = ModelStorage(true, 12_000_000_000, 3_000_000_000)
        phone.recommended shouldBe LocalModel.LARGE
        phone.copy(supported = false).recommended shouldBe null
        phone.copy(ram = 6_000_000_000).recommended shouldBe LocalModel.MEDIUM
        phone.copy(available = 1_200_000_000).recommended shouldBe LocalModel.SMALL
        phone.copy(available = 0).recommended shouldBe null
        val partial = phone.copy(available = 900_000_000, partial = mapOf(LocalModel.SMALL to 400_000_000L))
        partial.recommended shouldBe LocalModel.SMALL
        phone.copy(available = 0, installed = setOf(LocalModel.SMALL)).recommended shouldBe LocalModel.SMALL
    }

    @Test
    fun `verify file content before enabling downloaded models`() = runTest {
        val file = File.createTempFile("model", ".part")
        try {
            file.writeText("abc")
            val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            file.matchesDigest(expected) shouldBe true
            file.writeText("abd")
            file.matchesDigest(expected) shouldBe false
        } finally {
            file.delete()
        }
    }
}
