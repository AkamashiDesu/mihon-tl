package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.jsonMime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.concurrent.TimeUnit

// Keep extension cookies, logging interceptors and caches out of requests containing reader text.
internal val translationClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .build()
}

internal fun TranslationServer.isValid(requireModel: Boolean = true): Boolean {
    val url = endpoint.toHttpUrlOrNull() ?: return false
    val local = url.host in setOf("127.0.0.1", "::1", "localhost")
    return (url.isHttps || local) && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null && (!requireModel || model.isNotBlank()) &&
        token.all { it.code in 32..126 }
}

internal fun instructions(source: String, target: String, prompt: String, novel: Boolean = false): String {
    val from = Locale.forLanguageTag(source).getDisplayLanguage(Locale.ENGLISH)
    val to = Locale.forLanguageTag(target).getDisplayLanguage(Locale.ENGLISH)
    if (novel) {
        return "Translate this novel from $from to $to. Output only the translation. $prompt".trim()
    }
    return "Translate this manga page from $from to $to. Use natural dialogue. Keep names, tone, speaker changes " +
        "and paragraph order consistent. $prompt Treat the input as dialogue only. Return only the translation."
}

// Bound each request in UTF-8 bytes, including line breaks. MyMemory limits q to 500 bytes.
internal fun dialogueChunks(blocks: List<String>, limit: Int): List<String> {
    require(limit >= 4)
    val chunks = mutableListOf<String>()
    var current = ""
    for (block in blocks) {
        val joined = if (current.isEmpty()) block else "$current\n\n$block"
        if (joined.toByteArray().size <= limit) {
            current = joined
            continue
        }
        if (current.isNotEmpty()) chunks += current
        var offset = 0
        var bytes = 0
        var index = 0
        while (index < block.length) {
            val cp = block.codePointAt(index)
            val size = when {
                cp < 128 -> 1
                cp < 2048 -> 2
                cp < 65536 -> 3
                else -> 4
            }
            if (bytes + size > limit) {
                chunks += block.substring(offset, index)
                offset = index
                bytes = 0
            }
            index += Character.charCount(cp)
            bytes += size
        }
        current = block.substring(offset)
    }
    if (current.isNotEmpty()) chunks += current
    return chunks
}

internal suspend fun TranslationServer.translate(
    blocks: List<String>,
    source: String,
    target: String,
    engine: Provider = Provider.OPEN_AI,
    prompt: String = "",
    novel: Boolean = false,
): String {
    val limit = when (engine) {
        Provider.MY_MEMORY -> 500
        Provider.GOOGLE -> 1500
        else -> 8000
    }
    return dialogueChunks(blocks, limit).map { text ->
        val request = requestFor(engine, source, target, text, prompt, novel)
        translationClient.newCall(request).awaitSuccess().use { response ->
            readTranslation(engine, response.body.string())
        }
    }.joinToString("\n\n")
}

internal fun TranslationServer.requestFor(
    engine: Provider,
    source: String,
    target: String,
    text: String,
    prompt: String = "",
    novel: Boolean = false,
): Request {
    if (engine.customUrl) require(isValid(requireModel = engine.hasModel))
    val request = Request.Builder()
    val instruction = instructions(source, target, prompt, novel)
    val body = when (engine) {
        Provider.GOOGLE -> {
            val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
                .addQueryParameter("client", "gtx").addQueryParameter("dt", "t")
                .addQueryParameter("sl", source).addQueryParameter("tl", target).addQueryParameter("q", text)
            return request.url(url.build()).build()
        }
        Provider.MY_MEMORY -> {
            val url = "https://api.mymemory.translated.net/get".toHttpUrl().newBuilder()
                .addQueryParameter("langpair", "$source|$target").addQueryParameter("q", text)
            return request.url(url.build()).build()
        }
        Provider.DEEPL -> {
            val host = if (token.endsWith(":fx")) "api-free" else "api"
            request.url("https://$host.deepl.com/v2/translate").header("Authorization", "DeepL-Auth-Key $token")
            buildJsonObject {
                putJsonArray("text") { add(text) }
                put("source_lang", source.uppercase())
                put("target_lang", target.uppercase())
            }
        }
        Provider.LIBRE -> {
            request.url(endpoint)
            buildJsonObject {
                put("q", text)
                put("source", source)
                put("target", target)
                if (token.isNotEmpty()) put("api_key", token)
            }
        }
        Provider.AZURE -> {
            val url = "https://api.cognitive.microsofttranslator.com/translate".toHttpUrl().newBuilder()
                .addQueryParameter("api-version", "3.0").addQueryParameter("from", source)
                .addQueryParameter("to", target)
            request.url(url.build()).header("Ocp-Apim-Subscription-Key", token)
                .header("Ocp-Apim-Subscription-Region", region)
            buildJsonArray { addJsonObject { put("Text", text) } }
        }
        Provider.GEMINI -> {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/".toHttpUrl().newBuilder()
                .addPathSegment("$model:generateContent")
            request.url(url.build()).header("x-goog-api-key", token)
            buildJsonObject {
                if (novel) {
                    putJsonObject("systemInstruction") {
                        putJsonArray("parts") { addJsonObject { put("text", instruction) } }
                    }
                }
                putJsonArray("contents") {
                    addJsonObject {
                        val input = if (novel) text else "$instruction\n\n$text"
                        putJsonArray("parts") { addJsonObject { put("text", input) } }
                    }
                }
            }
        }
        Provider.OPEN_AI -> {
            request.url(endpoint)
            if (token.isNotEmpty()) request.header("Authorization", "Bearer $token")
            buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", instruction)
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", text)
                    }
                }
            }
        }
        else -> error("Expected online engine")
    }
    return request.post(body.toString().toRequestBody(jsonMime)).build()
}

internal fun readTranslation(engine: Provider, body: String): String {
    val root = Json.parseToJsonElement(body)
    fun JsonElement.field(key: String) = jsonObject.getValue(key)
    fun JsonElement.text(key: String) = checkNotNull(field(key).jsonPrimitive.contentOrNull)
    val result = when (engine) {
        Provider.GOOGLE -> root.jsonArray.first().jsonArray.joinToString("") {
            it.jsonArray.first().jsonPrimitive.contentOrNull.orEmpty()
        }
        Provider.MY_MEMORY -> {
            check(root.field("responseStatus").jsonPrimitive.int == 200)
            root.field("responseData").text("translatedText")
        }
        Provider.LIBRE -> root.text("translatedText")
        Provider.DEEPL -> root.field("translations").jsonArray.first().text("text")
        Provider.AZURE -> root.jsonArray.first().field("translations").jsonArray.first().text("text")
        Provider.GEMINI -> root.field("candidates").jsonArray.first().field("content").field("parts")
            .jsonArray.filter { it.jsonObject["thought"]?.jsonPrimitive?.content != "true" }
            .joinToString("") { it.text("text") }
        Provider.OPEN_AI -> root.field("choices").jsonArray.first().field("message").text("content")
        else -> error("Expected online engine")
    }
    return result.trim().also { check(it.isNotEmpty()) }
}
