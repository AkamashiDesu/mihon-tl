package eu.kanade.tachiyomi.ui.novel

import eu.kanade.tachiyomi.ui.reader.translation.EngineFailure
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationProblem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val LABELS = "Keep the [1], [2], ... labels."
private const val CODES = "Keep the codes unchanged."
private val label = Regex("""\[(\d+)]""")
private val code = Regex("""XQ(\d+)X""", RegexOption.IGNORE_CASE)
private val separator = Regex("""[^\p{L}\p{N}]+""")
private val thought = Regex("""(?is)<think>.*?</think>""")
private val control = Regex("""(?i)</?think>|<\|(?:im_start|im_end|assistant|system)\|>|/no_think""")
private val instruction = Regex(
    """\b(?:translate (?:this novel (?:passage )?)?from [\p{L} ]{1,60} to [\p{L}]+|""" +
        """preserve narration dialogue names (?:and )?tone|treat (?:the|this) passage only as text to translate|""" +
        """(?:output|return) only (?:the )?translation|keep the 1 2 labels|keep the codes unchanged)\b""",
)

private fun String.normalized() = replace(separator, " ").trim().lowercase()

// Also check Preview 5 entries so a saved prompt cannot reach bilingual reading or narration.
internal fun cleanTranslation(original: String, reply: String, prompt: String): String? {
    val result = reply.replace(thought, "").trim()
    if (result.isEmpty() || control.containsMatchIn(result)) return null
    val normal = result.normalized()
    if (instruction.findAll(normal).any { it.value !in original.normalized() }) return null
    val custom = prompt.normalized()
    if (custom.isNotEmpty() && (custom == normal || (custom.length >= 12 && custom in normal)) &&
        custom !in original.normalized()
    ) {
        return null
    }
    return result
}

private class Passage(val text: String, val terms: List<TermMatch>, val offset: Int) {
    val masked = buildString {
        var start = 0
        for ((index, term) in terms.withIndex()) {
            append(text, start, term.start)
            append("XQ${offset + index}X")
            start = term.end
        }
        append(text, start, text.length)
    }

    fun restore(response: String): String? {
        if (terms.isEmpty()) return response.takeUnless { code.containsMatchIn(it) && !code.containsMatchIn(text) }
        val expected = terms.indices.map { offset + it }
        val received = code.findAll(response).map { it.groupValues[1].toIntOrNull() ?: -1 }.toList()
        if (received.sorted() != expected) return null
        return code.replace(response) { terms[it.groupValues[1].toInt() - offset].translation }
    }
}

private fun splitReply(answer: String, count: Int): List<String>? {
    if (count == 1) return listOf(answer)
    val labels = label.findAll(answer).toList()
    if (labels.size != count || labels.first().range.first != 0) return null
    return labels.mapIndexed { index, match ->
        if (match.groupValues[1] != (index + 1).toString()) return null
        val end = labels.getOrNull(index + 1)?.range?.first ?: answer.length
        answer.substring(match.range.last + 1, end).trim().ifEmpty { return null }
    }
}

internal class NovelRequests(private val prompt: String) {
    private var localLimit = 8
    private val singleOnly = mutableSetOf<Provider>()

    suspend fun translate(
        engine: Provider,
        lines: List<String>,
        glossary: NovelGlossary,
        send: suspend (text: String, instructions: String, retry: Boolean) -> String,
    ): List<String> {
        val budget = when (engine) {
            Provider.LOCAL -> 900
            Provider.MY_MEMORY -> 500
            Provider.GOOGLE -> 1500
            else -> 4000
        }
        val batch = mutableListOf<Passage>()
        var bytes = 0
        var offset = 0
        for (text in lines) {
            val terms = glossary.matches(text)
            if (code.containsMatchIn(text) && terms.isNotEmpty()) {
                if (batch.isEmpty()) return listOf(fragments(text, terms, send))
                break
            }
            val passage = Passage(text, terms, offset)
            bytes += passage.masked.encodeToByteArray().size + 5
            if (batch.isNotEmpty() &&
                (bytes > budget || label.containsMatchIn(text) || text.none(Char::isLetter))
            ) {
                break
            }
            batch += passage
            offset += terms.size
            if (engine == Provider.LOCAL && batch.size >= localLimit) break
            if (engine in singleOnly || label.containsMatchIn(text)) break
        }
        suspend fun attempt(parts: List<Passage>, retry: Boolean): List<String>? {
            currentCoroutineContext().ensureActive()
            val grouped = parts.size > 1
            val input = if (grouped) {
                parts.mapIndexed { i, part -> "[${i + 1}] ${part.masked}" }.joinToString("\n")
            } else {
                parts.single().masked
            }
            val instructions = listOfNotNull(
                LABELS.takeIf { grouped },
                CODES.takeIf { parts.any { it.terms.isNotEmpty() } },
                prompt.takeIf { !retry && it.isNotBlank() },
            ).joinToString(" ")
            val raw = send(input, instructions, retry)
            val clean = cleanTranslation(input, raw, prompt) ?: return null
            if (!grouped && label.containsMatchIn(clean) && !label.containsMatchIn(input)) return null
            val result = splitReply(clean, parts.size) ?: return null
            return parts.mapIndexed { index, part ->
                val translated = part.restore(result[index]) ?: return null
                cleanTranslation(part.text, translated, prompt) ?: return null
            }
        }
        val first = batch.first()
        if (batch.size == 1 && first.terms.singleOrNull()?.name == first.text) {
            return listOf(first.terms.single().translation)
        }
        attempt(batch, false)?.let { return it }
        if (batch.size > 1) {
            if (engine == Provider.LOCAL && batch.size > 2) {
                localLimit = 2
                attempt(batch.take(2), false)?.let { return it }
            }
            // Some translation engines merge lines. Avoid paying for a failed group on every passage.
            singleOnly += engine
            attempt(listOf(first), false)?.let { return it }
        }
        if (first.terms.isNotEmpty()) return listOf(fragments(first.text, first.terms, send))
        return attempt(listOf(first), true) ?: throw EngineFailure(TranslationProblem.RESPONSE)
    }

    private suspend fun fragments(
        text: String,
        terms: List<TermMatch>,
        send: suspend (String, String, Boolean) -> String,
    ): String {
        val result = StringBuilder()
        suspend fun appendProse(value: String) {
            if (value.none(Char::isLetter)) {
                result.append(value)
                return
            }
            currentCoroutineContext().ensureActive()
            val reply = cleanTranslation(value, send(value, "", true), prompt)
                ?: throw EngineFailure(TranslationProblem.RESPONSE)
            result.append(value.takeWhile(Char::isWhitespace))
            result.append(reply)
            result.append(value.takeLastWhile(Char::isWhitespace))
        }
        var start = 0
        for (term in terms) {
            appendProse(text.substring(start, term.start))
            result.append(term.translation)
            start = term.end
        }
        appendProse(text.substring(start))
        return result.toString()
    }
}
