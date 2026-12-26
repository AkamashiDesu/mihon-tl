package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
import com.googlecode.tesseract.android.TessBaseAPI.PageSegMode
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.File

private const val MODEL_BASE =
    "https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/e12c65a915945e4c28e237a9b52bc4a8f39a0cec"

private val checksums = mapOf(
    "eng" to "8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba",
    "kor" to "f888d4038348a0c3d25151e7f452bda0d74ca275b18cab146798bcbb94084fff",
    "jpn" to "36bdf9ac823f5911e624c30d0553e890b8abc7c31a65b3ef14da943658c40b79",
    "jpn_vert" to "1258be6eb2a9851f18043234ad18cca13ed32690bfff62b335c898bbea371548",
    "chi_sim" to "4fef2d1306c8e87616d4d3e4c6c67faf5d44be3342290cf8f2f0f6e3aa7e735b",
    "chi_sim_vert" to "ea672a78157199c333aa12ec4e74550077689b545df5fc770903716850c8b2e5",
)

internal fun tessLanguage(language: String, vertical: Boolean): String? = when (language) {
    "ja" -> if (vertical) "jpn_vert" else "jpn"
    "zh" -> if (vertical) "chi_sim_vert" else "chi_sim"
    "ko" -> "kor"
    "en" -> "eng"
    else -> null
}

// ML Kit locates the lettering. Tesseract reads individual crops so panel borders don't enter its page segmentation.
internal class TesseractOcr(private val directory: File) {
    private var loaded: Pair<String, TessBaseAPI>? = null

    private suspend fun load(language: String): TessBaseAPI {
        loaded?.takeIf { it.first == language }?.let { return it.second }
        close()
        val file = File(directory, "tessdata/$language.traineddata")
        val digest = checksums.getValue(language)
        if (!file.isFile || !file.matchesDigest(digest)) {
            val folder = checkNotNull(file.parentFile)
            folder.mkdirs()
            val part = File.createTempFile(language, ".part", folder)
            try {
                val request = Request.Builder().url("$MODEL_BASE/${file.name}").build()
                translationClient.newCall(request).awaitSuccess().use { response ->
                    response.body.byteStream().use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count == -1) break
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
                check(part.matchesDigest(digest) && part.renameTo(file))
            } finally {
                part.delete()
            }
        }
        val api = TessBaseAPI()
        loaded = language to api
        check(api.init(directory.path, language))
        return api
    }

    suspend fun read(bitmap: Bitmap, blocks: List<DialogueBlock>, language: String): List<DialogueBlock> {
        val api = try {
            load(language)
        } catch (e: CancellationException) {
            throw e
        } catch (_: LinkageError) {
            throw EngineFailure(TranslationProblem.OCR_MODEL)
        } catch (_: Exception) {
            throw EngineFailure(TranslationProblem.OCR_MODEL)
        }
        val vertical = language.endsWith("_vert")
        val mode = when {
            blocks.isEmpty() && vertical -> PageSegMode.PSM_AUTO
            blocks.isEmpty() -> PageSegMode.PSM_SPARSE_TEXT
            vertical -> PageSegMode.PSM_SINGLE_BLOCK_VERT_TEXT
            else -> PageSegMode.PSM_SINGLE_BLOCK
        }
        api.setPageSegMode(mode)
        api.setImage(bitmap)
        try {
            if (blocks.isEmpty()) return api.findLines(bitmap)
            return blocks.map { block ->
                currentCoroutineContext().ensureActive()
                val box = block.box
                val padding = maxOf(1, minOf(box.width, box.height) / 12)
                val left = maxOf(0, box.left - padding)
                val top = maxOf(0, box.top - padding)
                val right = minOf(bitmap.width, box.right + padding)
                val bottom = minOf(bitmap.height, box.bottom + padding)
                api.setRectangle(left, top, right - left, bottom - top)
                val text = api.getUTF8Text().orEmpty().trim()
                val join = if (language == "eng" || language == "kor") " " else ""
                if (text.any(Char::isLetterOrDigit) && api.meanConfidence() >= 35) {
                    block.copy(text = text.lines().joinToString(join) { it.trim() })
                } else {
                    block
                }
            }
        } finally {
            api.clear()
        }
    }

    private fun TessBaseAPI.findLines(bitmap: Bitmap): List<DialogueBlock> {
        if (getUTF8Text().isNullOrBlank()) return emptyList()
        val iterator = resultIterator ?: return emptyList()
        val lines = mutableListOf<DialogueBlock>()
        try {
            iterator.begin()
            do {
                val text = iterator.getUTF8Text(RIL_TEXTLINE).orEmpty().trim()
                if (text.isBlank() || iterator.confidence(RIL_TEXTLINE) < 50) continue
                val rect = iterator.getBoundingRect(RIL_TEXTLINE)
                val box = TextBox(rect.left, rect.top, rect.right, rect.bottom)
                val clipped = box.clipped(bitmap.width, bitmap.height) ?: continue
                lines += DialogueBlock(text, clipped)
            } while (iterator.next(RIL_TEXTLINE))
        } finally {
            iterator.delete()
        }
        return lines
    }

    fun close() {
        loaded?.second?.recycle()
        loaded = null
    }
}
