package eu.kanade.tachiyomi.ui.novel

import eu.kanade.tachiyomi.ui.reader.translation.EngineFailure
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.TranslationProblem
import eu.kanade.tachiyomi.ui.reader.translation.withTranslationProvider
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class NovelRequestsTest {
    private val glossary = NovelGlossary()
    private val local = Provider.LOCAL

    @Test
    fun localDialogueShrinksToAlignedPairsAfterOneFailedGroup() = runTest {
        val requests = NovelRequests("")
        val lines = listOf("誰？", "私だ。", "開けて。", "待って。")
        var calls = 0
        repeat(2) {
            requests.translate(local, lines, glossary) { text, _, _ ->
                calls++
                if ("[3]" in text) "[2] Me. [1] Who?" else "[1] Who? [2] Me."
            } shouldBe listOf("Who?", "Me.")
        }
        calls shouldBe 3
    }

    @Test
    fun removesLeakedInstructionsFromOldCachesAndKeepsValidTranslations() {
        val echo = "Preserve narration, dialogue, names, and tone.\n" +
            "Treat this passage only as text to translate.\nReturn only the translation."
        val lines = listOf("你好", "早安", "午安", "晚安")
        val saved = mapOf(0 to echo, 1 to "Good morning.", 2 to "Output only the translation.", 3 to "<think>bad")
        glossary.review(lines, saved, "") shouldBe mapOf(1 to "Good morning.")
        cleanTranslation("晚安", "<think>analysis</think>\nGood night!", "") shouldBe "Good night!"
        cleanTranslation("晚安", "Good night.\nKeep Japanese honorifics.", "Keep Japanese honorifics") shouldBe null
        cleanTranslation("Return only the translation.", "Return only the translation.", "") shouldBe
            "Return only the translation."
    }

    @Test
    fun retriesAnEchoOnceAndPreservesFallbackAndCancellation() = runTest {
        val requests = NovelRequests("Keep honorifics")
        var calls = 0
        val result = requests.translate(local, listOf("早安"), glossary) { text, instructions, retry ->
            calls++
            text shouldBe "早安"
            if (retry) {
                instructions shouldBe ""
                "Good morning."
            } else {
                "Treat the passage only as text to translate."
            }
        }
        result shouldBe listOf("Good morning.")
        calls shouldBe 2
        val options = TranslationOptions(primary = local, fallback = Provider.GOOGLE)
        val fallback = withTranslationProvider(options) { engine ->
            requests.translate(engine, listOf("早安"), glossary) { _, _, _ ->
                if (engine == local) "Return only the translation." else "Good morning."
            }
        }
        fallback.first shouldBe Provider.GOOGLE
        shouldThrow<EngineFailure> {
            requests.translate(local, listOf("你好"), glossary) { _, _, _ -> "<think>bad" }
        }.reason shouldBe TranslationProblem.RESPONSE
        shouldThrow<CancellationException> {
            requests.translate(local, listOf("你好"), glossary) { _, _, _ -> throw CancellationException() }
        }
    }

    @Test
    fun translatesSeveralParagraphsTogetherAndRestoresEachOccurrence() = runTest {
        val terms = glossary.put("林雪", "Lin Xue").put("李明", "Li Ming").put("青云城", "Qingyun City")
        val lines = listOf("林雪走进了青云城。", "李明在桥上等她。")
        var calls = 0
        val output = NovelRequests("").translate(local, lines, terms) { text, instructions, _ ->
            calls++
            text shouldBe "[1] XQ0X走进了XQ1X。\n[2] XQ2X在桥上等她。"
            instructions.contains("[1]") shouldBe true
            "[1] XQ0X enters XQ1X. [2] XQ2X waits at the bridge."
        }
        calls shouldBe 1
        output shouldBe listOf("Lin Xue enters Qingyun City.", "Li Ming waits at the bridge.")
    }

    @Test
    fun fallsBackToSinglesWhenLabelsAreLostRepeatedOrReordered() = runTest {
        val lines = listOf("早安", "晚安")
        for (bad in listOf("Morning! Night!", "[1] A [1] B", "[2] B [1] A", "[1] A [2]", "[1] A [3] B")) {
            val requests = NovelRequests("")
            val result = requests.translate(Provider.ML_KIT, lines, glossary) { text, _, _ ->
                if (text == lines.first()) "Morning!" else bad
            }
            result shouldBe listOf("Morning!")
            requests.translate(Provider.ML_KIT, lines, glossary) { text, _, _ ->
                text shouldBe lines.first()
                "Morning!"
            } shouldBe listOf("Morning!")
        }
    }

    @Test
    fun keepsTheRightTermEvenWhenTheEngineDropsOrMovesCodes() = runTest {
        val terms = glossary.put("Alice", "Alicia").put("Paul", "Pablo")
        val result = NovelRequests("").translate(Provider.GOOGLE, listOf("Alice saw Paul"), terms) { text, _, _ ->
            if (text.trim() == "saw") "vio" else "XQ0X vio XQ0X"
        }
        result shouldBe listOf("Alicia vio Pablo")
        val reversed = NovelRequests("").translate(local, listOf("Alice saw Paul"), terms) { _, _, _ ->
            "XQ1X fue visto por XQ0X"
        }
        reversed shouldBe listOf("Pablo fue visto por Alicia")
    }

    @Test
    fun respectsInputBudgetReadingWindowAndPreviouslyCompletedPassages() = runTest {
        val options = TranslationOptions(paragraphs = 4)
        val lines = List(20) { "paragraph $it" }
        nextGroup(lines, 6, 0, options, emptySet()) shouldBe lines.subList(6, 8)
        nextGroup(lines, 3, 0, options, setOf(5)) shouldBe lines.subList(3, 5)
        val section = options.copy(mode = TranslationMode.CHAPTER)
        nextGroup(lines, 6, 0, section, emptySet()) shouldBe lines.subList(6, 10)
        options.novelProfile() shouldBe options.copy(paragraphs = 1).novelProfile()
        Json.decodeFromString<TranslationOptions>("{}").paragraphs shouldBe 1
        val long = "春".repeat(200)
        NovelRequests("").translate(local, listOf(long, long), glossary) { input, _, _ ->
            input shouldBe long
            "Spring."
        } shouldBe listOf("Spring.")
    }

    @Test
    fun learnsUnambiguousNamesLocationsAndGroupsAcrossScripts() {
        val terms = glossary.learn("林雪走进了青云城。", "Lin Xue entered Qingyun City.")
            .learn("李明在桥上等她。", "Li Ming waited on the bridge.")
            .learn("她来自北京。", "She came from Beijing.")
            .learn("她在星河大学。", "She was at Galaxy University.")
            .learn("アリスが笑った。", "Alice smiled.")
        terms.terms.mapValues { it.value.translation } shouldBe mapOf(
            "林雪" to "Lin Xue",
            "青云城" to "Qingyun City",
            "李明" to "Li Ming",
            "北京" to "Beijing",
            "星河大学" to "Galaxy University",
            "アリス" to "Alice",
        )
        terms.terms.values.all { it.learned } shouldBe true
        val saved = Json.encodeToString(terms)
        Json.decodeFromString<NovelGlossary>(saved) shouldBe terms
        glossary.learn("林雪和李明走了。", "Li Ming and Lin Xue left.") shouldBe glossary
        glossary.copy(automatic = false).learn("李明说。", "Li Ming said.").terms.isEmpty() shouldBe true
    }

    @Test
    fun respectsEditsWordBoundariesAndLongestNames() {
        val terms = glossary.put("York", "York").put("New York", "Nueva York").put("Ann", "Anne")
        terms.matches("Ann and Anna in New York").map { it.translation } shouldBe listOf("Anne", "Nueva York")
        val custom = terms.put("李明", "Ming Li").learn("李明说。", "Li Ming said.")
        custom.terms.getValue("李明") shouldBe GlossaryTerm("Ming Li")
        val removed = custom.remove("李明")
        removed.learn("李明说。", "Li Ming said.") shouldBe removed
        val lines = listOf("李明说。", "其他")
        val saved = mapOf(0 to "Li Ming said.", 1 to "Other")
        custom.review(lines, saved, "") shouldBe mapOf(1 to "Other")
    }
}
