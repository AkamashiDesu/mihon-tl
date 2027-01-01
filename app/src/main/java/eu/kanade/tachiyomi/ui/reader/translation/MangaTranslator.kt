package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.core.graphics.scale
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream

internal enum class TranslationProblem {
    KEY,
    LIMIT,
    NETWORK,
    MODEL,
    ENGINE,
    RESPONSE,
    LANGUAGE,
    OCR_MODEL,
    OCR_SERVICE,
}

internal class EngineFailure(val reason: TranslationProblem) : Exception()

internal suspend fun translateWithFallback(
    options: TranslationOptions,
    translate: suspend (Provider) -> List<DialogueBlock>,
): Pair<Provider, List<DialogueBlock>> = withTranslationProvider(options) { provider ->
    translate(provider).also { blocks ->
        check(blocks.isNotEmpty() && blocks.all { it.text.isNotBlank() })
    }
}

internal suspend fun <T> withTranslationProvider(
    options: TranslationOptions,
    translate: suspend (Provider) -> T,
): Pair<Provider, T> {
    val engines = listOfNotNull(options.primary, options.fallback).distinct()
    for (engine in engines) {
        currentCoroutineContext().ensureActive()
        try {
            val translated = translate(engine)
            return engine to translated
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (engine != engines.last()) continue
            val reason = when {
                e is EngineFailure -> e.reason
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
    private val settings: TranslationSettings,
    sourceHint: String?,
) : PageTranslator {
    private val tess = TesseractOcr(settings.ocrDirectory)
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
        val hint = options.layout.language ?: page.chapter.chapter.language?.let(TranslateLanguage::fromLanguageTag)
            ?: sourceLanguage
        val language = if (auto) hint ?: "ja" else options.source
        val pageText = try {
            readPage(stream, language, auto && hint == null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EngineFailure) {
            throw e
        } catch (_: Exception) {
            return@withContext PageTranslation.RecognitionError
        }
        if (pageText.regions.isEmpty()) return@withContext PageTranslation.Success("")
        val recognized = pageText.regions.joinToString("\n") { it.text }
        val source = if (auto) detect(recognized, hint) else language
        val dialogue = readingOrder(pageText.regions, source, options.layout)
        val original = dialogue.joinToString("\n\n") { it.firstReading ?: it.text }
        val verified = if (options.checkOcr && options.ocr == OcrEngine.HYBRID && options.primary == Provider.LOCAL) {
            confirmReading(dialogue)
        } else {
            dialogue
        }
        if (source == options.target) {
            return@withContext PageTranslation.Success(original, original, source)
        }

        // Providers may combine paragraphs or add line breaks. Never infer region boundaries from their output.
        val (engine, regions) = translateWithFallback(options) { provider ->
            if (provider == Provider.ML_KIT) {
                translateOffline(verified, source)
            } else {
                translateRegions(verified) { text ->
                    if (provider == Provider.LOCAL) {
                        val prompt = instructions(source, options.target, options.prompt)
                        val prompts = dialogueChunks(listOf(text), 900).map { "$prompt\n\n$it" }
                        settings.models.translate(options.localModel, options.localStyle, prompts)
                    } else {
                        val server = options.config(provider)
                        server.translate(listOf(text), source, options.target, provider, options.prompt)
                    }
                }
            }
        }
        PageTranslation.Success(
            regions.joinToString("\n\n") { it.text },
            original,
            source,
            engine,
            engine != options.primary,
            pageText.copy(regions = regions),
        )
    }

    private suspend fun confirmReading(dialogue: List<DialogueBlock>): List<DialogueBlock> {
        var asked = false
        return dialogue.map { block ->
            val raw = block.firstReading ?: return@map block
            val answer = if (!asked && block.text.length <= 64) {
                asked = true
                try {
                    settings.models.translate(
                        options.localModel,
                        LocalStyle.PRECISE,
                        listOf("A: $raw\nB: ${block.text}"),
                        instruction = "Reply B only if B is clearly spelled better. Otherwise reply A.",
                        tokenLimit = 8,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            approvedReading(block, answer)
        }
    }

    private suspend fun detect(text: String, hint: String?): String {
        scriptLanguage(text)?.let { return it }
        if (text.any { it in '\u4e00'..'\u9fff' }) return if (hint == "ja") "ja" else "zh"
        if (hint != null && text.count(Char::isLetter) < 12) return hint
        val identified = LanguageIdentification.getClient().use { it.identifyLanguage(text).await() }
        return TranslateLanguage.fromLanguageTag(identified) ?: hint ?: throw EngineFailure(TranslationProblem.LANGUAGE)
    }

    internal suspend fun readPage(stream: () -> InputStream, language: String, auto: Boolean): PageOverlay {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream().use { BitmapFactory.decodeStream(it, null, bounds) }
        val width = bounds.outWidth
        val height = bounds.outHeight
        val sample = sampleSize(width, height)
        if ((height > 4096 && height > width * 2) || (options.highDetail && sample > 1)) {
            val decoder = stream().use {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= 31) {
                    BitmapRegionDecoder.newInstance(it)
                } else {
                    BitmapRegionDecoder.newInstance(it, false)
                }
            }
            if (decoder != null) {
                try {
                    val results = mutableListOf<DialogueBlock>()
                    for ((tile, core) in tiles(width, height)) {
                        currentCoroutineContext().ensureActive()
                        val area = Rect(tile.left, tile.top, tile.right, tile.bottom)
                        val bitmap = checkNotNull(decoder.decodeRegion(area, null))
                        recognize(bitmap, language, auto, tile).filterTo(results) { block ->
                            val box = block.box
                            box.left + box.width / 2 in core.left until core.right &&
                                box.centerY in core.top until core.bottom
                        }
                    }
                    return PageOverlay(width, height, results)
                } finally {
                    decoder.recycle()
                }
            }
        }
        val decode = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = checkNotNull(stream().use { BitmapFactory.decodeStream(it, null, decode) })
        return PageOverlay(width, height, recognize(bitmap, language, auto, TextBox(0, 0, width, height)))
    }

    private suspend fun recognize(
        decoded: Bitmap,
        language: String,
        auto: Boolean,
        tile: TextBox,
    ): List<DialogueBlock> {
        val bitmap = if (options.highDetail && decoded.width * decoded.height <= 1_250_000) {
            decoded.scale(decoded.width * 2, decoded.height * 2).also { decoded.recycle() }
        } else {
            decoded
        }
        try {
            val lines = when (options.ocr) {
                OcrEngine.OCR_SPACE -> spaceOcr(bitmap, options.spaceKey)
                OcrEngine.CLOUD_VISION -> cloudVision(bitmap, language.takeUnless { auto }, options.visionKey)
                else -> readLines(bitmap, language, auto)
            }
            val valid = lines.mapNotNull { line ->
                line.box.clipped(bitmap.width, bitmap.height)?.let { line.copy(box = it) }
            }
            val script = if (auto && valid.none { block -> block.text.any { it in '\u3041'..'\u9fff' } }) {
                "en"
            } else {
                language
            }
            val grouped = groupLines(valid, options.layout, script)
            val blocks = if (options.ocr == OcrEngine.HYBRID) {
                verifyCrops(bitmap, grouped, language)
            } else if (options.ocr == OcrEngine.TESSERACT) {
                val model = options.tesseractModel
                    ?: throw EngineFailure(TranslationProblem.OCR_MODEL)
                val readings = tess.read(bitmap, grouped, model)
                if (grouped.isEmpty()) groupLines(readings, options.layout, language) else readings
            } else {
                grouped
            }
            val areas = blocks.map { bitmap.letteringArea(it, valid) }
            return areas.mapIndexedNotNull { index, region ->
                fun overlaps(area: TextBox) = areas.indices.any { other ->
                    index != other && (
                        area.intersects(areas[other].box) ||
                            areas[other].lettering?.intersects(area) == true
                        )
                }
                fun map(area: TextBox) = area.toPage(tile, bitmap.width, bitmap.height)
                    .takeIf { it.width > 0 && it.height > 0 }
                val box =
                    map(if (overlaps(region.box)) blocks[index].box else region.box) ?: return@mapIndexedNotNull null
                val lettering = region.lettering?.takeUnless(::overlaps)?.let(::map)
                region.copy(box = box, lettering = lettering)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun verifyCrops(
        bitmap: Bitmap,
        blocks: List<DialogueBlock>,
        language: String,
    ): List<DialogueBlock> {
        val model = options.tesseractModel ?: return blocks
        val targets = blocks.filter {
            it.box.width * it.box.height <= 250_000 && (it.text.length <= 12 || '�' in it.text)
        }.sortedByDescending { '�' in it.text }.take(6)
        if (targets.isEmpty() && blocks.isNotEmpty()) return blocks
        val checks = try {
            tess.read(bitmap, targets, model)
        } catch (_: EngineFailure) {
            return blocks
        }
        if (blocks.isEmpty()) return groupLines(checks, options.layout, language)
        return blocks.map { block ->
            val index = targets.indexOf(block)
            if (index < 0 || checks[index].text == block.text) return@map block
            val box = block.box
            val crop = Bitmap.createBitmap(bitmap, box.left, box.top, box.width, box.height)
            val enlarged = crop.scale(box.width * 2, box.height * 2)
            if (crop !== bitmap) crop.recycle()
            try {
                val retry = readLines(enlarged, language, false).singleOrNull()?.text
                consensus(block, checks[index].text, retry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                block
            } finally {
                enlarged.recycle()
            }
        }
    }

    private suspend fun readLines(bitmap: Bitmap, language: String, auto: Boolean): List<DialogueBlock> {
        val image = InputImage.fromBitmap(bitmap, 0)
        suspend fun read(code: String): List<DialogueBlock> {
            currentCoroutineContext().ensureActive()
            // ML Kit does not cancel its native task when await is cancelled. Keep the bitmap alive until it finishes.
            val result = withContext(NonCancellable) { recognizer(code).process(image).await() }
            currentCoroutineContext().ensureActive()
            return result.textBlocks.flatMap { block ->
                block.lines.mapNotNull { line ->
                    val box = line.boundingBox ?: return@mapNotNull null
                    DialogueBlock(line.text, TextBox(box.left, box.top, box.right, box.bottom))
                }
            }
        }
        val first = read(language)
        if (!auto || first.any { scriptLanguage(it.text) == "ja" }) return first
        val alternative = read("ko")
        return if (alternative.sumOf { it.text.count(::isHangul) } >= 2 || first.isEmpty()) alternative else first
    }

    private suspend fun translateOffline(dialogue: List<DialogueBlock>, source: String): List<DialogueBlock> {
        val config = TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(options.target).build()
        return Translation.getClient(config).use { translator ->
            translator.downloadModelIfNeeded().await()
            translateRegions(dialogue) { text ->
                dialogueChunks(listOf(text), 1800).map { translator.translate(it).await() }.joinToString(" ")
            }
        }
    }

    override fun close() {
        tess.close()
        recognizers.values.forEach { it.close() }
    }
}

internal suspend fun translateRegions(
    dialogue: List<DialogueBlock>,
    translate: suspend (String) -> String,
): List<DialogueBlock> = dialogue.map { region ->
    currentCoroutineContext().ensureActive()
    val text = translate(region.text).trim()
    region.copy(text = text)
}

private fun isHangul(c: Char) = c in '\uac00'..'\ud7a3'

internal fun scriptLanguage(text: String): String? = when {
    text.any(::isHangul) -> "ko"
    text.any { it in '\u3041'..'\u30ff' } -> "ja"
    else -> null
}

internal fun sampleSize(width: Int, height: Int): Int {
    require(width > 0 && height > 0)
    var sample = 1
    while (width.toLong() / sample * (height / sample) > 5_000_000 || maxOf(width, height) / sample > 8192) {
        sample *= 2
    }
    return sample
}

internal fun consensus(block: DialogueBlock, second: String, retry: String?): DialogueBlock {
    val first = block.text
    if (retry != second || first.length != second.length || first.length < 3) return block
    val i = first.indices.singleOrNull { first[it] != second[it] } ?: return block
    val before = first[i]
    val after = second[i]
    if (!after.isLetter() || first.none {
            it.isLetter() && Character.UnicodeScript.of(it.code) ==
                Character.UnicodeScript.of(after.code)
        }
    ) {
        return block
    }
    if (before != '�' && !(
            i > 0 && before.isLowerCase() && after.isLowerCase() &&
                first[i - 1].isLowerCase() && Character.UnicodeScript.of(before.code) ==
                Character.UnicodeScript.of(after.code)
            )
    ) {
        return block
    }
    return block.copy(text = second, firstReading = first)
}

internal fun approvedReading(block: DialogueBlock, answer: String?) =
    if (answer == "B") block else block.copy(text = block.firstReading ?: block.text)
