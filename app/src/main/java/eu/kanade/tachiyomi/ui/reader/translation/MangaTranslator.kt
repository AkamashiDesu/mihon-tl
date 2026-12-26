package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.BitmapFactory
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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

internal class MangaTranslator(private val options: TranslationOptions) : PageTranslator {

    private val recognizer = when (options.source) {
        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val translator = if (options.server == null) {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(options.source)
                .setTargetLanguage(options.target)
                .build(),
        )
    } else {
        null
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

        val blocks = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            stream().use { BitmapFactory.decodeStream(it, null, bounds) }
            val decode = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            }
            val bitmap = checkNotNull(stream().use { BitmapFactory.decodeStream(it, null, decode) })
            val text = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
            bitmap.recycle()
            text.textBlocks.map { it.text.trim() }.filter { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext PageTranslation.RecognitionError
        }

        if (blocks.isEmpty()) return@withContext PageTranslation.Success("")
        currentCoroutineContext().ensureActive()
        val output = if (translator != null) {
            translator.downloadModelIfNeeded().await()
            blocks.map { block ->
                currentCoroutineContext().ensureActive()
                translator.translate(block).await()
            }.joinToString("\n\n")
        } else {
            checkNotNull(options.server).translate(blocks, options.source, options.target)
        }
        check(output.isNotBlank())
        PageTranslation.Success(output)
    }

    override fun close() {
        translator?.close()
        recognizer.close()
    }
}

// Leave room for the viewer and OCR's own buffers even on long strips.
internal fun sampleSize(width: Int, height: Int): Int {
    require(width > 0 && height > 0)
    var sample = 1
    while (width.toLong() / sample * (height / sample) > 5_000_000 || maxOf(width, height) / sample > 8192) {
        sample *= 2
    }
    return sample
}
