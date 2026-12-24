package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class FallbackChatClientTest {
    private class Fake(val name: String, var failCode: Int? = null, var retry: Long? = null) : ChatClient {
        var calls = 0
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            calls++
            failCode?.let { throw ChatApiException("x", code = it, retryAfterSec = retry) }
            return ChatMessage("assistant", name)
        }
    }
    private val msgs = listOf(ChatMessage("user", "hi"))

    @Test fun usesPrimaryWhenOk() = runTest {
        val p = Fake("p"); val f = Fake("f")
        assertEquals("p", FallbackChatClient(p, f, FallbackHold()).complete(msgs, emptyList()).content)
        assertEquals(0, f.calls)
    }

    @Test fun overloadSwitchesAndSticksForThisRequest() = runTest {
        val p = Fake("p", 503); val f = Fake("f")
        val c = FallbackChatClient(p, f, FallbackHold())
        assertEquals("f", c.complete(msgs, emptyList()).content)
        assertEquals("f", c.complete(msgs, emptyList()).content)
        assertEquals(1, p.calls)
        assertTrue(c.usingFallback)
    }

    @Test fun notesOnlyWhenFallbackAnswered() = runTest {
        val ok = FallbackChatClient(Fake("p"), Fake("f"), FallbackHold(), fallbackName = "fm")
        ok.complete(msgs, emptyList())
        assertEquals(null, ok.fallbackNote())
        val over = FallbackChatClient(Fake("p", 503), Fake("f"), FallbackHold(), fallbackName = "fm")
        over.complete(msgs, emptyList())
        assertTrue(over.fallbackNote()!!.contains("fm"))
    }

    @Test fun otherErrorsAreNotRetried() = runTest {
        val p = Fake("p", 401); val f = Fake("f")
        assertFailsWith<ChatApiException> { FallbackChatClient(p, f, FallbackHold()).complete(msgs, emptyList()) }
        assertEquals(0, f.calls)
    }

    @Test fun nextRequestStartsFromPrimaryAgain() = runTest {
        val p = Fake("p", 503); val f = Fake("f")
        FallbackChatClient(p, f, FallbackHold()).complete(msgs, emptyList())
        p.failCode = null
        assertEquals("p", FallbackChatClient(p, f, FallbackHold()).complete(msgs, emptyList()).content)
    }

    @Test fun holdSkipsPrimaryUntilExpired() = runTest {
        var now = 0L
        val hold = FallbackHold(holdMs = 1000, clock = { now })
        val p = Fake("p", 503); val f = Fake("f")
        FallbackChatClient(p, f, hold).complete(msgs, emptyList())
        p.failCode = null
        now = 999
        assertEquals("f", FallbackChatClient(p, f, hold).complete(msgs, emptyList()).content)
        assertEquals(1, p.calls)
        now = 1000
        assertEquals("p", FallbackChatClient(p, f, hold).complete(msgs, emptyList()).content)
        assertEquals(2, p.calls)
    }

    @Test fun holdIgnoredWithoutFallback() = runTest {
        val hold = FallbackHold().apply { trip() }
        assertEquals("p", FallbackChatClient(Fake("p"), null, hold).complete(msgs, emptyList()).content)
    }

    @Test fun logsTimings() = runTest {
        val lines = mutableListOf<String>()
        val c = FallbackChatClient(Fake("p", 503), Fake("f"), FallbackHold(), { lines += it }, "pm", "fm")
        c.complete(msgs, emptyList())
        c.complete(msgs, emptyList())
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("pm 과부하(503)"))
        assertTrue(lines[1].startsWith("fm 성공") && lines[1].contains("예비 전환"))
        assertTrue(lines[2].contains("예비 유지"))
    }

    @Test fun otherErrorsDoNotTripHold() = runTest {
        val hold = FallbackHold()
        runCatching { FallbackChatClient(Fake("p", 401), Fake("f"), hold).complete(msgs, emptyList()) }
        assertTrue(!hold.active())
    }

    @Test fun quotaSwitchesAndSaysWhy() = runTest {
        val p = Fake("p", 429); val f = Fake("f")
        val c = FallbackChatClient(p, f, FallbackHold(), fallbackName = "fm")
        assertEquals("f", c.complete(msgs, emptyList()).content)
        assertEquals("한도를 다 써서 예비 모델(fm)이 답했어요", c.fallbackNote())
    }

    @Test fun quotaHoldUsesServerTimeOrOneHour() = runTest {
        for ((retry, ms) in listOf(35L to 35_000L, null to 3_600_000L, 999_999L to 3_600_000L)) {
            var now = 0L
            val hold = FallbackHold(clock = { now })
            val p = Fake("p", 429, retry)
            FallbackChatClient(p, Fake("f"), hold).complete(msgs, emptyList())
            now = ms - 1
            val held = FallbackChatClient(p, Fake("f"), hold, fallbackName = "fm")
            held.complete(msgs, emptyList())
            assertEquals(1, p.calls)
            assertTrue(held.fallbackNote()!!.startsWith("한도를 다 써서"))
            now = ms
            assertTrue(!hold.active())
        }
    }

    @Test fun heldPrimaryIsTriedWhenFallbackRunsOut() = runTest {
        val hold = FallbackHold().apply { tripQuota(null) }
        val c = FallbackChatClient(Fake("p"), Fake("f", 429), hold)
        assertEquals("p", c.complete(msgs, emptyList()).content)
        assertEquals(null, c.fallbackNote())
        assertTrue(!hold.active())
    }

    @Test fun bothOutOfQuota() = runTest {
        for (hold in listOf(FallbackHold(), FallbackHold().apply { tripQuota(null) })) {
            val p = Fake("p", 429); val f = Fake("f", 429)
            val e = assertFailsWith<ChatApiException> { FallbackChatClient(p, f, hold).complete(msgs, emptyList()) }
            assertTrue("둘 다 한도" in e.userMessage)
            assertEquals(429, e.code)
            assertEquals(listOf(1, 1), listOf(p.calls, f.calls))
        }
    }

    @Test fun quotaThenBrokenFallbackTellsBoth() = runTest {
        val e = assertFailsWith<ChatApiException> { FallbackChatClient(Fake("p", 429), Fake("f", 404), FallbackHold(), fallbackName = "fm").complete(msgs, emptyList()) }
        assertTrue("한도를 다 썼고" in e.userMessage && "fm" in e.userMessage)
        assertEquals(404, e.code)
    }

    @Test fun quotaWithoutFallbackHintsAtSetting() = runTest {
        val e = assertFailsWith<ChatApiException> { FallbackChatClient(Fake("p", 429, 7), null).complete(msgs, emptyList()) }
        assertTrue(e.userMessage.endsWith(FallbackChatClient.NO_FALLBACK_HINT))
        assertEquals(7L, e.retryAfterSec)
    }

    @Test fun readsWhenQuotaResets() {
        val minute = """[{"error":{"code":429,"message":"Please retry in 34.07s.","details":[{"retryDelay":"34s"}]}}]"""
        assertEquals(35L, quotaRetrySec(minute, null))
        assertEquals(35L, quotaRetrySec("Please retry in 34.07s.", null))
        assertEquals(7L, quotaRetrySec(minute, 7))
        assertEquals(null, quotaRetrySec("""{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","retryDelay":"34s"}""", 34))
        assertEquals(null, quotaRetrySec("", null))
    }
}
