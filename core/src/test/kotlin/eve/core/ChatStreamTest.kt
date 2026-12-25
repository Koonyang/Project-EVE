package eve.core

import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class ChatStreamTest {
    private val server = MockWebServer().apply { start() }
    private val msgs = listOf(ChatMessage("user", "hi"))
    private val whole = """{"choices":[{"message":{"role":"assistant","content":"안녕"}}]}"""

    @AfterEach fun tearDown() = runCatching { server.shutdown() }.let { }

    private fun client(model: String = "m", effort: ThinkingEffort = ThinkingEffort.AUTO) =
        OpenAiChatClient(server.url("/v1").toString(), "k", model, effort = effort)

    private fun sse(vararg data: String) = MockResponse().setHeader("Content-Type", "text/event-stream; charset=utf-8")
        .setBody(data.joinToString("") { "data: $it\n\n" })

    private fun text(t: String) = """{"choices":[{"index":0,"delta":{"content":"$t"}}]}"""
    private fun call(json: String) = """{"choices":[{"index":0,"delta":{"tool_calls":[$json]}}]}"""

    @Test fun textArrivesPieceByPiece() = runTest {
        server.enqueue(sse("""{"choices":[{"index":0,"delta":{"role":"assistant"}}]}""", text("안"), text("녕"), """{"choices":[]}""", "[DONE]"))
        val seen = mutableListOf<String>()
        val r = client().complete(msgs, emptyList()) { seen += it }
        assertEquals(listOf("안", "안녕"), seen)
        assertEquals("안녕", r.content)
        assertNull(r.toolCalls)
        assertTrue(server.takeRequest().body.readUtf8().contains("\"stream\":true"))
    }

    @Test fun plainRequestDoesNotMentionStream() = runTest {
        server.enqueue(MockResponse().setBody(whole))
        client().complete(msgs, emptyList())
        assertTrue(!server.takeRequest().body.readUtf8().contains("stream"))
    }

    @Test fun toolCallArgumentsAreJoined() = runTest {
        server.enqueue(sse(
            call("""{"index":0,"id":"a","type":"function","function":{"name":"set_timer","arguments":""}}"""),
            call("""{"index":0,"function":{"arguments":"{\"seconds\""}}"""),
            call("""{"index":0,"function":{"arguments":":5}"}}"""),
            call("""{"index":1,"id":"b","function":{"name":"call","arguments":"{}"}}"""),
            "[DONE]",
        ))
        val calls = client().complete(msgs, emptyList()) {}.toolCalls!!
        assertEquals(listOf("a", "b"), calls.map { it.id })
        assertEquals("""{"seconds":5}""", calls[0].function.arguments)
        assertEquals("call", calls[1].function.name)
    }

    /** Gemini는 도구 호출을 통째로 보내면서 번호를 모두 0으로 주거나 빼먹는다. */
    @Test fun geminiStyleCallsStaySeparateAndKeepSignature() = runTest {
        server.enqueue(sse(
            call("""{"index":0,"id":"a","function":{"name":"x","arguments":"{}"},"extra_content":{"google":{"thought_signature":"S"}}}"""),
            call("""{"index":0,"id":"b","function":{"name":"x","arguments":"{}"}}"""),
            call("""{"function":{"name":"y","arguments":"{}"}}"""),
            call("""{"function":{"name":"y","arguments":"{}"}}"""),
        ))
        val calls = client().complete(msgs, emptyList()) {}.toolCalls!!
        assertEquals(listOf("x", "x", "y", "y"), calls.map { it.function.name })
        assertTrue(calls[0].extraContent.toString().contains("\"S\""))
        assertTrue(calls.all { it.function.arguments == "{}" })
    }

    @Test fun serverThatIgnoresStreamStillWorks() = runTest {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(whole))
        assertEquals("안녕", client().complete(msgs, emptyList()) { error("조각이 없어야 함") }.content)
    }

    @Test fun rejectedStreamFallsBackOnceAndIsRemembered() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        repeat(2) { server.enqueue(MockResponse().setBody(whole)) }
        assertEquals("안녕", client("nostream").complete(msgs, emptyList()) {}.content)
        client("nostream").complete(msgs, emptyList()) {}
        assertEquals(listOf(true, false, false), List(3) { server.takeRequest().body.readUtf8().contains("\"stream\"") })
    }

    /** 생각 강도 때문에 거절된 거면 다음부터 강도만 빼고 조각 전송은 계속 쓴다. */
    @Test fun rejectedEffortDoesNotDisableStream() = runTest {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(400).setBody("{}")) }
        server.enqueue(MockResponse().setBody(whole))
        server.enqueue(sse(text("응"), "[DONE]"))
        val c = client("noeffort", ThinkingEffort.HIGH)
        c.complete(msgs, emptyList()) {}
        assertEquals("응", c.complete(msgs, emptyList()) {}.content)
        repeat(3) { server.takeRequest() }
        val last = server.takeRequest().body.readUtf8()
        assertTrue(last.contains("\"stream\":true") && !last.contains("reasoning_effort"))
    }

    @Test fun httpErrorKeepsCodeForFallback() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("{}"))
        val e = assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) {} }
        assertEquals(429 to 7L, e.code to e.retryAfterSec)
    }

    @Test fun errorInsideStreamIsReported() = runTest {
        server.enqueue(sse(text("음"), """{"error":{"code":503,"message":"overloaded"}}"""))
        val e = assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) {} }
        assertEquals(503, e.code)
        assertTrue(e.userMessage.contains("overloaded"))
    }

    @Test fun emptyStreamIsAnError() = runTest {
        server.enqueue(sse("[DONE]"))
        assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) {} }
    }

    @Test fun brokenConnectionIsFriendly() = runTest {
        server.enqueue(sse(text("음"), text("x".repeat(20_000))).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val e = assertFailsWith<ChatApiException> { client().complete(msgs, emptyList()) {} }
        assertTrue(e.userMessage.contains("네트워크"), e.userMessage)
    }

    @Test fun firstPieceComesBeforeTheEnd() = runTest {
        // 128바이트씩 0.3초마다: 다 받기 전에 첫 조각이 와야 한다.
        server.enqueue(sse(text("하나"), text("둘"), text("셋"), text("넷"), text("다섯"), "[DONE]").throttleBody(128, 300, TimeUnit.MILLISECONDS))
        var first = 0L
        client().complete(msgs, emptyList()) { if (first == 0L) first = System.nanoTime() }
        assertTrue((System.nanoTime() - first) / 1_000_000 >= 250)
    }

    // ---- 넘겨 받는 층 ----

    private class Streaming(val pieces: List<String>, val fail: Int? = null, val calls: List<ToolCall>? = null) : ChatClient {
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = error("조각 전송으로 불러야 함")
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit): ChatMessage {
            pieces.indices.forEach { onText(pieces.take(it + 1).joinToString("")) }
            if (fail != null) throw ChatApiException("x", code = fail)
            return ChatMessage("assistant", pieces.joinToString(""), calls)
        }
    }

    @Test fun fallbackModelStreamsToo() = runTest {
        val seen = mutableListOf<String>()
        val c = FallbackChatClient(Streaming(emptyList(), 503), Streaming(listOf("예", "비")))
        assertEquals("예비", c.complete(msgs, emptyList()) { seen += it }.content)
        assertEquals(listOf("예", "예비"), seen)
    }

    @Test fun agentDropsWordsSaidBeforeATool() = runTest {
        val seen = mutableListOf<String?>()
        val replies = ArrayDeque(listOf(
            Streaming(listOf("잠깐만요"), calls = listOf(ToolCall("1", function = FunctionCall("calculate", """{"expr":"1+1"}""")))),
            Streaming(listOf("2예요")),
        ))
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = error("x")
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit) =
                replies.removeFirst().complete(messages, tools, onText)
        }
        assertEquals("2예요", Agent(client, { "2" }, onDraft = { seen += it }).run(mutableListOf(), "1+1"))
        assertEquals(listOf("잠깐만요", null, "2예요"), seen)
    }
}
