package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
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
