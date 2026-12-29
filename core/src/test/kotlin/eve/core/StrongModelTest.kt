package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class StrongModelTest {
    private class Fake(vararg replies: ChatMessage, val failCode: Int? = null) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        val sent = mutableListOf<List<ChatMessage>>()
        val tools = mutableListOf<List<String>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            sent += messages
            this.tools += tools.map { it.function.name }
            failCode?.let { throw ChatApiException("x", code = it) }
            return queue.removeFirst()
        }
    }

    private fun say(t: String) = ChatMessage("assistant", t)
    private fun calls(vararg names: Pair<String, String>) = ChatMessage("assistant", toolCalls = names.mapIndexed { i, (n, a) ->
        ToolCall("c$i", function = FunctionCall(n, a))
    })
    private val harder = THINK_HARDER to "{}"
    private fun agent(n: Fake, s: Fake?, executor: ActionExecutor = ActionExecutor { "ok" }) =
        Agent(n, executor, strongClient = s, strongName = "pro")

    @Test fun easyQuestionStaysOnNormal() = runTest {
        val n = Fake(say("네")); val s = Fake()
        val a = agent(n, s)
        assertEquals("네", a.run(mutableListOf(), "안녕"))
        assertTrue(THINK_HARDER in n.tools[0])
        assertTrue(s.sent.isEmpty())
        assertNull(a.strongNote())
    }

    @Test fun toolHiddenWithoutStrongModel() = runTest {
        val n = Fake(say("네"))
        agent(n, null).run(mutableListOf(), "깊게 생각해 봐")
        assertFalse(THINK_HARDER in n.tools[0])
    }

    @Test fun escalatesAndLeavesNoTrace() = runTest {
        val executed = mutableListOf<Action>()
        val n = Fake(calls(harder, "open_app" to """{"name":"a"}""")); val s = Fake(say("깊은 답"))
        val history = mutableListOf<ChatMessage>()
        val a = agent(n, s) { executed += it; "ok" }
        assertEquals("깊은 답", a.run(history, "어려운 질문"))
        assertTrue(executed.isEmpty())
        assertEquals(n.sent[0], s.sent[0])
        assertFalse(THINK_HARDER in s.tools[0])
        assertEquals(listOf("system", "user", "assistant"), history.map { it.role })
        assertTrue(a.strongNote()!!.contains("pro"))
    }

    @Test fun strongKeepsUsingToolsUntilDone() = runTest {
        val n = Fake(calls(harder)); val s = Fake(calls("web_search" to """{"query":"a"}"""), say("찾은 답"))
        assertEquals("찾은 답", agent(n, s).run(mutableListOf(), "비교해줘"))
        assertEquals(1, n.sent.size)
        assertEquals(2, s.sent.size)
    }

    @Test fun strongFailureFallsBackToNormal() = runTest {
        val n = Fake(calls(harder), say("평소 답")); val s = Fake(failCode = 429)
        val a = agent(n, s)
        assertEquals("평소 답", a.run(mutableListOf(), "어려운 질문"))
        assertFalse(THINK_HARDER in n.tools[1])
        assertEquals(1, s.sent.size)
        assertTrue(a.strongNote()!!.contains("한도"))
    }

    /** 터진 센 모델은 한동안 다시 기다리지 않는다. */
    @Test fun blockedStrongModelIsSkippedForAWhile() = runTest {
        var now = 0L
        val hold = FallbackHold(clock = { now })
        fun ask(n: Fake, s: Fake) = Agent(n, { "ok" }, strongClient = s, strongName = "pro", strongHold = hold)
        val broken = Fake(failCode = 503)
        assertEquals("평소 답", ask(Fake(say("평소 답")), broken).run(mutableListOf(), "깊게 생각해 봐"))
        assertEquals(1, broken.sent.size)

        val n = Fake(say("평소 답")); val a = ask(n, broken)
        a.run(mutableListOf(), "깊게 생각해 봐")
        assertEquals(1, broken.sent.size)
        assertFalse(THINK_HARDER in n.tools[0])
        assertTrue("조금 전에" in a.strongNote()!!)

        now += FallbackHold.DEFAULT_HOLD_MS
        assertEquals("센 답", ask(Fake(), Fake(say("센 답"))).run(mutableListOf(), "깊게 생각해 봐"))
    }

    @Test fun explicitRequestGoesStraightToStrong() = runTest {
        val n = Fake(); val s = Fake(say("답"))
        assertEquals("답", agent(n, s).run(mutableListOf(), "깊게 생각해 보고 답해줘"))
        assertTrue(n.sent.isEmpty())
    }

    @Test fun depthPhrases() {
        listOf("깊게 생각해 봐", "이거 잘 생각해보고 말해줘", "꼼꼼히 따져줘", "신중하게 고민해서 답해", "제대로 좀 분석해줘")
            .forEach { assertTrue(asksDeepThinking(it), it) }
        listOf("엄마 생각나", "잘 자", "7시 알람", "더 크게", "잘 생각이 안 나", "깊은 바다 사진", "볼륨 더 올려")
            .forEach { assertFalse(asksDeepThinking(it), it) }
    }

    @Test fun strongClientOnlyWhenDifferent() {
        fun c(s: String) = strongClientFor("https://x/v1", "k", "m", s, ThinkingEffort.AUTO)
        assertNull(c("")); assertNull(c(" m ")); assertNotNull(c("pro"))
    }
}
