package eu.kanade.tachiyomi.ui.reader.translation

import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress

class TranslationServerTest {
    @Test
    fun `sends only dialogue and instructions and reads chat completions`() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val received = CompletableDeferred<Pair<String, String>>()
        server.createContext("/v1/chat/completions") { exchange ->
            val token = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            received.complete(token to exchange.requestBody.bufferedReader().use { it.readText() })
            val reply = """{"choices":[{"message":{"content":"Hello!\n\nGoodbye!"}}]}""".toByteArray()
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        server.start()
        try {
            val endpoint = TranslationServer(
                endpoint = "http://127.0.0.1:${server.address.port}/v1/chat/completions",
                model = "test-model",
                token = "test-key",
            )
            val dialogue = listOf("こんにちは！", "さようなら！")
            endpoint.translate(dialogue, "ja", "en") shouldBe "Hello!\n\nGoodbye!"
            val (auth, body) = received.await()
            auth shouldBe "Bearer test-key"
            val json = Json.parseToJsonElement(body).jsonObject
            json.keys shouldBe setOf("model", "messages")
            json.getValue("model").jsonPrimitive.content shouldBe "test-model"
            val messages = json.getValue("messages").jsonArray
            messages.size shouldBe 2
            messages.last().jsonObject.getValue("content").jsonPrimitive.content shouldBe dialogue.joinToString("\n\n")
        } finally {
            server.stop(0)
        }
    }
}
