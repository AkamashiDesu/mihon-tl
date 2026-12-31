package eu.kanade.tachiyomi.ui.novel

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import eu.kanade.tachiyomi.ui.reader.translation.ComicLayout
import eu.kanade.tachiyomi.ui.reader.translation.EngineFailure
import eu.kanade.tachiyomi.ui.reader.translation.LocalStyle
import eu.kanade.tachiyomi.ui.reader.translation.OcrEngine
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.TranslationProblem
import eu.kanade.tachiyomi.ui.reader.translation.TranslationSettings
import eu.kanade.tachiyomi.ui.reader.translation.instructions
import eu.kanade.tachiyomi.ui.reader.translation.profile
import eu.kanade.tachiyomi.ui.reader.translation.scriptLanguage
import eu.kanade.tachiyomi.ui.reader.translation.translate
import eu.kanade.tachiyomi.ui.reader.translation.withTranslationProvider
import kotlinx.coroutines.tasks.await
import java.io.Closeable

internal fun TranslationOptions.novelProfile() = copy(
    layout = ComicLayout.AUTO,
    ocr = OcrEngine.ML_KIT,
    highDetail = false,
).profile()

internal fun nextPassage(
    count: Int,
    position: Int,
    mode: TranslationMode,
    ready: Set<Int>,
): Int? {
    val from = position.coerceIn(0, count)
    val end = if (mode == TranslationMode.CHAPTER) count else minOf(count, from + 8)
    return (from until end).firstOrNull { it !in ready }
        ?: if (mode == TranslationMode.CHAPTER) (0 until from).firstOrNull { it !in ready } else null
}

internal fun nextGroup(
    text: List<String>,
    start: Int,
    position: Int,
    options: TranslationOptions,
    ready: Set<Int>,
): List<String> {
    val window = if (options.mode == TranslationMode.CHAPTER) text.size else position + 8
    val end = minOf(text.size, window, start + options.paragraphs.coerceIn(1, 8))
    val stop = (start until end).firstOrNull { it in ready } ?: end
    return text.subList(start, stop)
}

internal suspend fun novelLanguage(language: String, text: String): String {
    val known = TranslateLanguage.fromLanguageTag(language)
    if (known != null) return known
    scriptLanguage(text)?.let { return it }
    val id = LanguageIdentification.getClient().use { it.identifyLanguage(text).await() }
    return TranslateLanguage.fromLanguageTag(id) ?: throw EngineFailure(TranslationProblem.LANGUAGE)
}

internal class NovelTranslator(
    private val settings: TranslationSettings,
    private val options: TranslationOptions,
    private val source: String,
) : Closeable {
    private var offline: Translator? = null
    private val requests = NovelRequests(options.prompt)

    suspend fun translate(lines: List<String>, glossary: NovelGlossary): Pair<Provider, List<String>> {
        if (source == options.target) return options.primary to lines
        if (lines.first().none(Char::isLetter)) return options.primary to lines.take(1)
        return withTranslationProvider(options) { engine ->
            requests.translate(engine, lines, glossary) { text, extra, retry ->
                when (engine) {
                    Provider.ML_KIT -> {
                        val translator = offline ?: Translation.getClient(
                            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(options.target)
                                .build(),
                        ).also {
                            offline = it
                            it.downloadModelIfNeeded().await()
                        }
                        translator.translate(text).await()
                    }
                    Provider.LOCAL -> settings.models.translate(
                        options.localModel,
                        if (retry) LocalStyle.PRECISE else options.localStyle,
                        listOf(text),
                        instructions(source, options.target, extra, novel = true),
                    )
                    else -> options.config(engine).translate(
                        listOf(text),
                        source,
                        options.target,
                        engine,
                        extra,
                        novel = true,
                    )
                }
            }
        }
    }

    override fun close() {
        offline?.close()
    }
}
