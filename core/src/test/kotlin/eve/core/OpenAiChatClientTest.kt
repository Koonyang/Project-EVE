package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class OpenAiChatClientTest {
    private val server = MockWebServer().apply { start() }
    private val ok = """{"choices":[{"message":{"role":"assistant","content":"안녕"}}]}"""
    private val msgs = listOf(ChatMessage("user", "hi"))

    @AfterEach fun tearDown() = runCatching { server.shutdown() }.let { }

    private fun client(base: String = server.url("/v1").toString()) = OpenAiChatClient(base, "k", "m")

    @Test fun sendsAuthAndModel() = runTest {
        server.enqueue(MockResponse().setBody(ok))
        val reply = client().complete(msgs, ToolCatalog.specs)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer k", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"model\":\"m\""))
        assertTrue(body.contains("\"tools\""))
        assertEquals("안녕", reply.content)
    }

    private fun thinking(model: String) =
        OpenAiChatClient(server.url("/v1").toString(), "k", model, effort = ThinkingEffort.HIGH)

    @Test fun effortSentOnlyWhenChosen() = runTest {
        repeat(2) { server.enqueue(MockResponse().setBody(ok)) }
        client().complete(msgs, emptyList())
        assertTrue(!server.takeRequest().body.readUtf8().contains("reasoning_effort"))
        thinking("m").complete(msgs, emptyList())
        assertTrue(server.takeRequest().body.readUtf8().contains("\"reasoning_effort\":\"high\""))
    }

    @Test fun unsupportedEffortIsDroppedAndRemembered() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        repeat(2) { server.enqueue(MockResponse().setBody(ok)) }
        assertEquals("안녕", thinking("old").complete(msgs, emptyList()).content)
        thinking("old").complete(msgs, emptyList())
        assertEquals(3, server.requestCount)
        assertEquals(listOf(true, false, false), List(3) { server.takeRequest().body.readUtf8().contains("reasoning_effort") })
    }

    @Test fun effortNotDroppedOnOtherErrors() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
        assertFailsWith<ChatApiException> { thinking("busy").complete(msgs, emptyList()) }
        assertEquals(1, server.requestCount)
    }

    @Test fun trailingSlashNormalized() = runTest {
        server.enqueue(MockResponse().setBody(ok))
        client(server.url("/v1/").toString() + "  ").complete(msgs, emptyList())
        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test fun unauthorizedGivesFriendlyError() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val e = assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) }
        assertTrue(e.userMessage.contains("API 키"), e.userMessage)
    }

    @Test fun serverErrorGivesFriendlyError() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
        val e = assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) }
        assertTrue(e.userMessage.contains("500"), e.userMessage)
    }

    @Test fun nonJsonGivesFriendlyError() = runTest {
        server.enqueue(MockResponse().setBody("<html>"))
        assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) }
    }

    @Test fun networkFailureGivesFriendlyError() = runTest {
        val base = server.url("/v1").toString()
        server.shutdown()
        val e = assertFailsWith<ChatApiException> { client(base).complete(msgs, emptyList()) }
        assertTrue(e.userMessage.contains("네트워크"), e.userMessage)
    }
}

class OpenAiChatClientTimeoutTest {
    @Test fun timeoutGivesFriendlyError() = runTest {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse().setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS).setBody("{}"))
        val http = okhttp3.OkHttpClient.Builder().readTimeout(java.time.Duration.ofMillis(300)).build()
        val e = assertFailsWith<ChatApiException> {
            OpenAiChatClient(server.url("/v1").toString(), "k", "m", http).complete(listOf(ChatMessage("user", "x")), emptyList())
        }
        assertTrue(e.userMessage.contains("시간"), e.userMessage)
        server.shutdown()
    }

    @Test fun defaultClientWaitsLongEnough() =
        assertTrue(OpenAiChatClient.DEFAULT_HTTP.readTimeoutMillis >= 60_000)
}

class OpenAiChatClientErrorBodyTest {
    @Test fun showsServerErrorMessage() = runTest {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"messages[2].content must be a string","type":"invalid_request_error"}}"""))
        val e = assertFailsWith<ChatApiException> {
            OpenAiChatClient(server.url("/v1").toString(), "k", "m").complete(listOf(ChatMessage("user", "x")), emptyList())
        }
        assertTrue(e.userMessage.contains("400"), e.userMessage)
        assertTrue(e.userMessage.contains("must be a string"), e.userMessage)
        server.shutdown()
    }

    @Test fun showsServerErrorArrayForm() = runTest {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse().setResponseCode(400).setBody("""[{"error":{"code":400,"message":"Invalid tool_call_id"}}]"""))
        val e = assertFailsWith<ChatApiException> {
            OpenAiChatClient(server.url("/v1").toString(), "k", "m").complete(listOf(ChatMessage("user", "x")), emptyList())
        }
        assertTrue(e.userMessage.contains("Invalid tool_call_id"), e.userMessage)
        server.shutdown()
    }
}

class OpenAiChatClientImageTest {
    private val server = MockWebServer().apply { start() }
    private val ok = """{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""

    @AfterEach fun tearDown() = runCatching { server.shutdown() }.let { }

    private fun client() = OpenAiChatClient(server.url("/v1").toString(), "k", "m")

    private fun sentMessages(): kotlinx.serialization.json.JsonArray {
        val body = EveJson.parseToJsonElement(server.takeRequest().body.readUtf8()) as kotlinx.serialization.json.JsonObject
        return body["messages"] as kotlinx.serialization.json.JsonArray
    }

    @Test fun imageMessageSentAsParts() = runTest {
        server.enqueue(MockResponse().setBody(ok))
        client().complete(listOf(ChatMessage("user", "화면", imageJpegBase64 = "QUJD")), emptyList())
        val content = (sentMessages()[0] as kotlinx.serialization.json.JsonObject)["content"] as kotlinx.serialization.json.JsonArray
        val text = content[0] as kotlinx.serialization.json.JsonObject
        assertEquals("text", (text["type"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("화면", (text["text"] as kotlinx.serialization.json.JsonPrimitive).content)
        val img = content[1] as kotlinx.serialization.json.JsonObject
        assertEquals("image_url", (img["type"] as kotlinx.serialization.json.JsonPrimitive).content)
        val url = ((img["image_url"] as kotlinx.serialization.json.JsonObject)["url"] as kotlinx.serialization.json.JsonPrimitive).content
        assertEquals("data:image/jpeg;base64,QUJD", url)
    }

    @Test fun plainMessageStaysString() = runTest {
        server.enqueue(MockResponse().setBody(ok))
        client().complete(listOf(ChatMessage("user", "hi")), emptyList())
        val c = (sentMessages()[0] as kotlinx.serialization.json.JsonObject)["content"]
        assertTrue(c is kotlinx.serialization.json.JsonPrimitive && c.content == "hi")
    }

    @Test fun rateLimitCarriesCodeAndRetryAfter() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("{}"))
        val e = assertFailsWith<ChatApiException> { client().complete(listOf(ChatMessage("user", "x")), emptyList()) }
        assertEquals(429, e.code)
        assertEquals(7L, e.retryAfterSec)
    }

    @Test fun badRequestCarriesCode() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        val e = assertFailsWith<ChatApiException> { client().complete(listOf(ChatMessage("user", "x")), emptyList()) }
        assertEquals(400, e.code)
    }
}

class OpenAiChatClientCancelTest {
    @Test fun cancelStopsWaitingForServer() = kotlinx.coroutines.runBlocking {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse().setHeadersDelay(10, java.util.concurrent.TimeUnit.SECONDS).setBody("{}"))
        val client = OpenAiChatClient(server.url("/v1").toString(), "k", "m")
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { client.complete(listOf(ChatMessage("user", "x")), emptyList()) }
        kotlinx.coroutines.delay(300)
        val t0 = System.currentTimeMillis()
        job.cancelAndJoin()
        assertTrue(System.currentTimeMillis() - t0 < 2000, "취소 후 2초 안에 끝나야 함")
        runCatching { server.shutdown() } // 지연 응답 중인 서버 스레드는 정리가 늦을 수 있음
        Unit
    }
}
