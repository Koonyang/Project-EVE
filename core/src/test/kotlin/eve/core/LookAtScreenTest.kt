package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class LookAtScreenTest {
    private class FakeClient(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        var tools: List<ToolSpec> = emptyList()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            this.tools = tools
            return queue.removeFirst()
        }
    }

    private fun toolCall(name: String, args: String) =
        ChatMessage("assistant", toolCalls = listOf(ToolCall("c1", function = FunctionCall(name, args))))

    @Test fun screenTextScrubbedAfterRun() = runTest {
        val history = mutableListOf<ChatMessage>()
        val c = FakeClient(toolCall("look_at_screen", "{}"), ChatMessage("assistant", "답"))
        val out = Agent(c, { "<화면>비밀 내용</화면>" }, screenAware = true).run(history, "이거 봐줘")
        assertEquals("답", out)
        assertTrue(history.none { it.content?.contains("비밀 내용") == true })
        assertTrue(history.any { it.role == "tool" && it.content == SCREEN_SCRUBBED })
    }

    @Test fun scrubbedEvenWhenTooManySteps() = runTest {
        val history = mutableListOf<ChatMessage>()
        // 한도(10번)까지 도구만 부르고 마무리 답도 비어 있는 경우
        val c = FakeClient(*Array(10) { toolCall("look_at_screen", "{}") }, ChatMessage("assistant", ""))
        Agent(c, { "<화면>비밀</화면>" }, screenAware = true).run(history, "봐")
        assertTrue(history.none { it.content?.contains("비밀") == true })
    }

    @Test fun toolHiddenWhenOff() = runTest {
        val c = FakeClient(ChatMessage("assistant", "ok"))
        Agent(c, { "" }).run(mutableListOf(), "hi")
        assertFalse(c.tools.any { it.function.name == "look_at_screen" })
    }

    @Test fun toolShownWhenOn() = runTest {
        val c = FakeClient(ChatMessage("assistant", "ok"))
        Agent(c, { "" }, screenAware = true).run(mutableListOf(), "hi")
        assertTrue(c.tools.any { it.function.name == "look_at_screen" })
    }

    @Test fun parse() {
        assertEquals(Action.LookAtScreen(null), ToolParser.parse("look_at_screen", "{}").getOrThrow())
        assertEquals(Action.LookAtScreen("날짜"), ToolParser.parse("look_at_screen", """{"question":"날짜"}""").getOrThrow())
    }

    @Test fun lockedRequiresUnlock() = assertEquals(Decision.REQUIRE_UNLOCK,
        decide(Action.LookAtScreen(null), SecurityContext(locked = true, voiceVerified = true, styleOk = true), false))
}
