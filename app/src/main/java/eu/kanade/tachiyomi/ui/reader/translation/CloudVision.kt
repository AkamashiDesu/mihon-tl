package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.util.Base64
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.jsonMime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException

internal suspend fun cloudVision(bitmap: Bitmap, language: String?, key: String): List<DialogueBlock> {
    val bytes = ByteArrayOutputStream()
    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, bytes))
    val image = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    val request = visionRequest(image, language, key)
    return try {
        translationClient.newCall(request).awaitSuccess().use { readVision(it.body.string()) }
    } catch (e: HttpException) {
        throw visionError(e.code)
    } catch (_: IOException) {
        throw EngineFailure(TranslationProblem.NETWORK)
    }
}

internal fun visionError(code: Int?) = EngineFailure(
    when (code) {
        3, 7, 16, 400, 401, 403 -> TranslationProblem.KEY
        8, 429 -> TranslationProblem.LIMIT
        else -> TranslationProblem.OCR_SERVICE
    },
)

internal fun visionRequest(image: String, language: String?, key: String): Request {
    require(key.isNotBlank())
    val body = buildJsonObject {
        putJsonArray("requests") {
            addJsonObject {
                putJsonObject("image") { put("content", image) }
                putJsonArray("features") { addJsonObject { put("type", "DOCUMENT_TEXT_DETECTION") } }
                if (language != null) {
                    putJsonObject("imageContext") { putJsonArray("languageHints") { add(language) } }
                }
            }
        }
    }
    return Request.Builder().url("https://vision.googleapis.com/v1/images:annotate")
        .header("X-Goog-Api-Key", key)
        .post(body.toString().toRequestBody(jsonMime))
        .build()
}

internal fun readVision(body: String): List<DialogueBlock> {
    val response = Json.parseToJsonElement(body).jsonObject.getValue("responses").jsonArray.first().jsonObject
    response["error"]?.let { throw visionError(it.jsonObject["code"]?.jsonPrimitive?.int) }
    val pages = response["fullTextAnnotation"]?.jsonObject?.get("pages")?.jsonArray ?: return emptyList()
    return pages.flatMap { page ->
        page.jsonObject["blocks"]?.jsonArray.orEmpty().flatMap { block ->
            block.jsonObject["paragraphs"]?.jsonArray.orEmpty().mapNotNull { paragraph ->
                val data = paragraph.jsonObject
                val vertices = data["boundingBox"]?.jsonObject?.get("vertices")?.jsonArray ?: return@mapNotNull null
                if (vertices.size < 4) return@mapNotNull null
                // Vision omits zero coordinates in its JSON encoding.
                val xs = vertices.map { it.jsonObject["x"]?.jsonPrimitive?.int ?: 0 }
                val ys = vertices.map { it.jsonObject["y"]?.jsonPrimitive?.int ?: 0 }
                val text = buildString {
                    for (word in data["words"]?.jsonArray.orEmpty()) {
                        for (symbol in word.jsonObject["symbols"]?.jsonArray.orEmpty()) {
                            val item = symbol.jsonObject
                            append(item.getValue("text").jsonPrimitive.content)
                            val type = item["property"]?.jsonObject?.get("detectedBreak")?.jsonObject?.get("type")
                            when (type?.jsonPrimitive?.content) {
                                "SPACE", "SURE_SPACE" -> append(' ')
                                "EOL_SURE_SPACE", "LINE_BREAK" -> append('\n')
                            }
                        }
                    }
                }
                DialogueBlock(text.trim(), TextBox(xs.min(), ys.min(), xs.max(), ys.max()))
            }
        }
    }
}
