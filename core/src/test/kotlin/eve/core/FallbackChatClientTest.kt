package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class FallbackChatClientTest {
    private class Fake(val name: String, var failCode: Int? = null) : ChatClient {
        var calls = 0
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            calls++
            failCode?.let { throw ChatApiException("x", code = it) }
            return ChatMessage("assistant", name)
        }
    }
    private val msgs = listOf(ChatMessage("user", "hi"))

    @Test fun usesPrimaryWhenOk() = runTest {
        val p = Fake("p"); val f = Fake("f")
        assertEquals("p", FallbackChatClient(p, f).complete(msgs, emptyList()).content)
        assertEquals(0, f.calls)
    }

    @Test fun overloadSwitchesAndSticksForThisRequest() = runTest {
        val p = Fake("p", 503); val f = Fake("f")
        val c = FallbackChatClient(p, f)
        assertEquals("f", c.complete(msgs, emptyList()).content)
        assertEquals("f", c.complete(msgs, emptyList()).content)
        assertEquals(1, p.calls)
        assertTrue(c.usingFallback)
    }

    @Test fun nextRequestStartsFromPrimaryAgain() = runTest {
        val p = Fake("p", 503); val f = Fake("f")
        FallbackChatClient(p, f).complete(msgs, emptyList())
        p.failCode = null
        assertEquals("p", FallbackChatClient(p, f).complete(msgs, emptyList()).content)
    }

    @Test fun otherErrorsAreNotRetried() = runTest {
        val p = Fake("p", 401); val f = Fake("f")
        assertFailsWith<ChatApiException> { FallbackChatClient(p, f).complete(msgs, emptyList()) }
        assertEquals(0, f.calls)
    }

    @Test fun blankOrSameFallbackMeansPlainClient() {
        assertTrue(chatClientFor("http://x", "k", "m", "") is OpenAiChatClient)
        assertTrue(chatClientFor("http://x", "k", "m", " m ") is OpenAiChatClient)
        assertTrue(chatClientFor("http://x", "k", "m", "m2") is FallbackChatClient)
    }
}
