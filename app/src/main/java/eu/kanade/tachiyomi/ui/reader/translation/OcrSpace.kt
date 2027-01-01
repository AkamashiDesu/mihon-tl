package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream

private val uploads = Mutex()
private val client by lazy { translationClient.newBuilder().retryOnConnectionFailure(false).build() }
private val budget = UploadBudget()

internal class UploadBudget {
    private val times = ArrayDeque<Long>()

    fun reserve(now: Long) {
        while (times.isNotEmpty() && now - times.first() >= 86_400_000L) times.removeFirst()
        if (times.size >= 100 || times.count { now - it < 60_000L } >= 10) {
            throw EngineFailure(TranslationProblem.LIMIT)
        }
        times.addLast(now)
    }
}

internal fun spaceRequest(bytes: ByteArray, key: String): Request {
    if (key.isBlank() || key.any { it.code !in 33..126 }) throw EngineFailure(TranslationProblem.KEY)
    if (bytes.size > 1_000_000) throw EngineFailure(TranslationProblem.LIMIT)
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("OCREngine", "2")
        .addFormDataPart("language", "auto")
        .addFormDataPart("isOverlayRequired", "true")
        .addFormDataPart("file", "tile.jpg", bytes.toRequestBody("image/jpeg".toMediaType()))
        .build()
    return Request.Builder().url("https://api.ocr.space/parse/image").header("apikey", key).post(body).build()
}

internal suspend fun spaceOcr(bitmap: Bitmap, key: String): List<DialogueBlock> = uploads.withLock {
    val bytes = ByteArrayOutputStream()
    for (quality in listOf(92, 72, 50)) {
        bytes.reset()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
        if (bytes.size() <= 1_000_000) break
    }
    val request = spaceRequest(bytes.toByteArray(), key)
    budget.reserve(android.os.SystemClock.elapsedRealtime())
    try {
        client.newCall(request).awaitSuccess().use {
            val source = it.body.source()
            if (source.request(4_000_001)) throw EngineFailure(TranslationProblem.OCR_SERVICE)
            readSpace(source.readUtf8())
        }
    } catch (e: HttpException) {
        throw visionError(e.code)
    }
}

internal fun readSpace(body: String): List<DialogueBlock> = try {
    val json = Json.parseToJsonElement(body).jsonObject
    check(!json.getValue("IsErroredOnProcessing").jsonPrimitive.boolean)
    val page = json.getValue("ParsedResults").jsonArray.single().jsonObject
    check(page.getValue("FileParseExitCode").jsonPrimitive.int == 1)
    val lines = page.getValue("TextOverlay").jsonObject.getValue("Lines").jsonArray
    lines.mapNotNull { item ->
        val line = item.jsonObject
        val words = line.getValue("Words").jsonArray
        val text = line["LineText"]?.jsonPrimitive?.content?.trim() ?: run {
            val parts = words.map { it.jsonObject.getValue("WordText").jsonPrimitive.content }
            val cjk = parts.any { word -> word.any { it in '\u3040'..'\u9fff' } }
            parts.joinToString(if (cjk) "" else " ")
        }
        if (text.isBlank()) return@mapNotNull null
        val box = words.map { entry ->
            fun number(field: String) = entry.jsonObject.getValue(field).jsonPrimitive.int.also {
                check(it in 0..100_000)
            }
            val x = number("Left")
            val y = number("Top")
            TextBox(x, y, x + number("Width"), y + number("Height"))
        }.reduce(TextBox::union)
        DialogueBlock(text, box)
    }
} catch (_: Exception) {
    throw EngineFailure(TranslationProblem.OCR_SERVICE)
}
