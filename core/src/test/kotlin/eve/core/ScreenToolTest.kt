package eve.core

import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ScreenToolTest {
    private class FakeClient(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        var calls = 0
        var tools: List<ToolSpec> = emptyList()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            calls++
            this.tools = tools
            return queue.removeFirst()
        }
    }

    private fun toolCall(name: String, args: String) =
        ChatMessage("assistant", toolCalls = listOf(ToolCall("c1", function = FunctionCall(name, args))))

    @Test fun parsesOperateScreen() {
        assertEquals(Action.OperateScreen("출석체크", "원신"),
            ToolParser.parse("operate_screen", """{"goal":"출석체크","app":"원신"}""").getOrThrow())
        assertNull((ToolParser.parse("operate_screen", """{"goal":"출석체크"}""").getOrThrow() as Action.OperateScreen).app)
        assertTrue(ToolParser.parse("operate_screen", """{"app":"원신"}""").isFailure)
    }

    @Test fun operateScreenIsTerminal() = runTest {
        val c = FakeClient(toolCall("operate_screen", """{"goal":"출석체크"}"""))
        val out = Agent(c, { "출석했어요" }, screenAgent = true).run(mutableListOf(), "출석")
        assertEquals("출석했어요", out)
        assertEquals(1, c.calls)
    }

    @Test fun hiddenWhenDisabled() = runTest {
        val off = FakeClient(ChatMessage("assistant", "응"))
        Agent(off, { "" }).run(mutableListOf(), "x")
        assertFalse(off.tools.any { it.function.name == "operate_screen" })
        val on = FakeClient(ChatMessage("assistant", "응"))
        Agent(on, { "" }, screenAgent = true).run(mutableListOf(), "x")
        assertTrue(on.tools.any { it.function.name == "operate_screen" })
    }

    @Test fun promptMentionsWhenEnabled() {
        val now = ZonedDateTime.now()
        assertTrue(systemPrompt(now, Locale.KOREA, screenAgent = true).contains("operate_screen"))
        assertFalse(systemPrompt(now, Locale.KOREA).contains("operate_screen"))
    }
}
