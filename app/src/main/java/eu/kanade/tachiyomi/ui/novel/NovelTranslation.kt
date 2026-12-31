package eu.kanade.tachiyomi.ui.novel

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import eu.kanade.tachiyomi.ui.reader.translation.ComicLayout
import eu.kanade.tachiyomi.ui.reader.translation.EngineFailure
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
    private val instruction = instructions(source, options.target, options.prompt, novel = true)

    suspend fun translate(text: String): Pair<Provider, String> {
        if (source == options.target || text.none(Char::isLetter)) return options.primary to text
        return withTranslationProvider(options) { engine ->
            val result = when (engine) {
                Provider.ML_KIT -> {
                    val translator = offline ?: Translation.getClient(
                        TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(options.target).build(),
                    ).also {
                        offline = it
                        it.downloadModelIfNeeded().await()
                    }
                    translator.translate(text).await()
                }
                Provider.LOCAL -> settings.models.translate(
                    options.localModel,
                    options.localStyle,
                    listOf(text),
                    instruction,
                )
                else -> options.config(engine).translate(
                    listOf(text),
                    source,
                    options.target,
                    engine,
                    options.prompt,
                    novel = true,
                )
            }
            result.trim().also { check(it.isNotEmpty()) }
        }
    }

    override fun close() {
        offline?.close()
    }
}
