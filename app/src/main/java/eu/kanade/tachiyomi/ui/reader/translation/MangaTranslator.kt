package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.annotation.RequiresApi
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream

internal enum class TranslationProblem { KEY, LIMIT, NETWORK, MODEL, ENGINE, LANGUAGE }

internal class EngineFailure(val reason: TranslationProblem) : Exception()

internal suspend fun translateWithFallback(
    options: TranslationOptions,
    translate: suspend (Provider) -> String,
): Pair<Provider, String> {
    val engines = listOfNotNull(options.primary, options.fallback).distinct()
    for (engine in engines) {
        currentCoroutineContext().ensureActive()
        try {
            val output = translate(engine).trim()
            check(output.isNotEmpty())
            return engine to output
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (engine != engines.last()) continue
            val reason = when {
                e is HttpException && e.code in listOf(401, 403) -> TranslationProblem.KEY
                e is HttpException && e.code == 429 -> TranslationProblem.LIMIT
                e is IOException -> TranslationProblem.NETWORK
                engine == Provider.LOCAL -> TranslationProblem.MODEL
                else -> TranslationProblem.ENGINE
            }
            throw EngineFailure(reason)
        }
    }
    error("Missing primary engine")
}

internal class MangaTranslator(
    private val options: TranslationOptions,
    private val models: LocalModels,
    sourceHint: String?,
) : PageTranslator {
    private val sourceLanguage = sourceHint?.let(TranslateLanguage::fromLanguageTag)
    private val recognizers = mutableMapOf<String, com.google.mlkit.vision.text.TextRecognizer>()

    private fun recognizer(language: String) = recognizers.getOrPut(language) {
        when (language) {
            "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
    }

    override suspend fun translate(page: ReaderPage): PageTranslation = withContext(Dispatchers.IO) {
        val stream = try {
            withTimeoutOrNull(60_000) {
                val loader = checkNotNull(page.chapter.pageLoader)
                loader.loadPage(page)
                val status = page.statusFlow.first { it == Page.State.Ready || it is Page.State.Error }
                page.stream.takeIf { status == Page.State.Ready }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return@withContext PageTranslation.LoadError

        val auto = options.source == "auto"
        val hint = page.chapter.chapter.language?.let(TranslateLanguage::fromLanguageTag) ?: sourceLanguage
        val language = if (auto) hint ?: "ja" else options.source
        val blocks = try {
            readPage(stream, language, auto && hint == null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext PageTranslation.RecognitionError
        }
        if (blocks.isEmpty()) return@withContext PageTranslation.Success("")
        val recognized = blocks.joinToString("\n") { it.text }
        val source = if (auto) detect(recognized, hint) else language
        val dialogue = readingOrder(blocks, source)
        val original = dialogue.joinToString("\n\n")
        if (source == options.target) {
            return@withContext PageTranslation.Success(original, original, source)
        }
        val (engine, result) = translateWithFallback(options) {
            when (it) {
                Provider.ML_KIT -> translateOffline(dialogue, source)
                Provider.LOCAL -> {
                    val model = LocalModel.valueOf(options.localModel)
                    val prompt = instructions(source, options.target, options.prompt)
                    models.translate(model, dialogueChunks(dialogue, 900).map { text -> "$prompt\n\n$text" })
                }
                else -> options.config(it).translate(dialogue, source, options.target, it, options.prompt)
            }
        }
        PageTranslation.Success(result, original, source, engine, engine != options.primary)
    }

    private suspend fun detect(text: String, hint: String?): String {
        scriptLanguage(text)?.let { return it }
        if (text.any { it in '\u4e00'..'\u9fff' }) return if (hint == "ja") "ja" else "zh"
        if (hint != null && text.count(Char::isLetter) < 12) return hint
        val identified = LanguageIdentification.getClient().use { it.identifyLanguage(text).await() }
        return TranslateLanguage.fromLanguageTag(identified) ?: hint ?: throw EngineFailure(TranslationProblem.LANGUAGE)
    }

    private suspend fun readPage(stream: () -> InputStream, language: String, auto: Boolean): List<DialogueBlock> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (Build.VERSION.SDK_INT >= 31 && bounds.outHeight > 4096 && bounds.outHeight > bounds.outWidth * 2) {
            return readStrip(stream, language, auto)
        }
        val decode = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        val bitmap = checkNotNull(stream().use { BitmapFactory.decodeStream(it, null, decode) })
        return recognize(bitmap, language, auto, 0)
    }

    // Overlap tiles so letters at a seam are visible. Only the tile containing the center keeps each bubble.
    @RequiresApi(31)
    private suspend fun readStrip(stream: () -> InputStream, language: String, auto: Boolean): List<DialogueBlock> {
        val decoder = stream().use { checkNotNull(BitmapRegionDecoder.newInstance(it)) }
        try {
            val sample = sampleSize(decoder.width, 2560)
            val decode = BitmapFactory.Options().apply { inSampleSize = sample }
            val results = mutableListOf<DialogueBlock>()
            for (start in 0 until decoder.height step 2048) {
                currentCoroutineContext().ensureActive()
                val top = maxOf(0, start - 256)
                val area = Rect(0, top, decoder.width, minOf(start + 2304, decoder.height))
                val bitmap = checkNotNull(decoder.decodeRegion(area, decode))
                recognize(bitmap, language, auto, top / sample).filterTo(results) {
                    (it.top + it.bottom) / 2 * sample in start until start + 2048
                }
            }
            return results
        } finally {
            decoder.recycle()
        }
    }

    private suspend fun recognize(bitmap: Bitmap, language: String, auto: Boolean, offset: Int): List<DialogueBlock> {
        val image = InputImage.fromBitmap(bitmap, 0)
        suspend fun read(code: String): List<DialogueBlock> {
            val result = recognizer(code).process(image).await()
            return result.textBlocks.mapNotNull { block ->
                val box = block.boundingBox ?: return@mapNotNull null
                val text = block.text.trim()
                if (text.none(Char::isLetterOrDigit)) return@mapNotNull null
                DialogueBlock(text, box.left, box.top + offset, box.bottom + offset)
            }
        }
        val first = read(language)
        val result = if (auto && first.none { scriptLanguage(it.text) == "ja" }) {
            val alternative = read("ko")
            if (alternative.sumOf { it.text.count(::isHangul) } >= 2 || first.isEmpty()) alternative else first
        } else {
            first
        }
        bitmap.recycle()
        return result
    }

    private suspend fun translateOffline(dialogue: List<String>, source: String): String {
        val config = TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(options.target).build()
        return Translation.getClient(config).use { translator ->
            translator.downloadModelIfNeeded().await()
            dialogueChunks(dialogue, 1800).map { chunk ->
                currentCoroutineContext().ensureActive()
                translator.translate(chunk).await()
            }.joinToString("\n\n")
        }
    }

    override fun close() {
        recognizers.values.forEach { it.close() }
    }
}

internal data class DialogueBlock(val text: String, val left: Int, val top: Int, val bottom: Int)

private fun isHangul(c: Char) = c in '\uac00'..'\ud7a3'

internal fun scriptLanguage(text: String): String? = when {
    text.any(::isHangul) -> "ko"
    text.any { it in '\u3041'..'\u30ff' } -> "ja"
    else -> null
}

internal fun readingOrder(blocks: List<DialogueBlock>, language: String): List<String> {
    val pending = blocks.sortedBy { it.top }.toMutableList()
    val result = mutableListOf<String>()
    val join = if (language == "ja" || language == "zh") "" else " "
    while (pending.isNotEmpty()) {
        val first = pending.first()
        val mid = maxOf(first.top, (first.top + first.bottom) / 2)
        val row = pending.takeWhile { it.top <= mid }
        pending.subList(0, row.size).clear()
        row.sortedBy { if (language == "ja") -it.left else it.left }.mapTo(result) {
            it.text.lines().joinToString(join) { line -> line.trim() }
        }
    }
    return result
}

internal fun sampleSize(width: Int, height: Int): Int {
    require(width > 0 && height > 0)
    var sample = 1
    while (width.toLong() / sample * (height / sample) > 5_000_000 || maxOf(width, height) / sample > 8192) {
        sample *= 2
    }
    return sample
}
