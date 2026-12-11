package eve.core

import eve.core.Decision.ALLOW
import eve.core.Decision.CONFIRM
import eve.core.Decision.REQUIRE_UNLOCK
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class RoutineToolTest {
    private class FakeClient(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        var calls = 0
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            calls++
            return queue.removeFirst()
        }
    }

    private fun toolCall(id: String, name: String, args: String) =
        ChatMessage("assistant", toolCalls = listOf(ToolCall(id, function = FunctionCall(name, args))))

    @Test fun parsesRunRoutine() =
        assertEquals(Action.RunRoutine("인강"), ToolParser.parse("run_routine", """{"name":"인강"}""").getOrThrow())

    @Test fun catalogHasRunRoutine() = assertTrue(ToolCatalog.specs.any { it.function.name == "run_routine" })

    @Test fun agentStopsAfterRunRoutine() = runTest {
        val client = FakeClient(toolCall("c1", "run_routine", """{"name":"인강"}"""))
        val history = mutableListOf<ChatMessage>()
        val out = Agent(client, { "인강 화면 열었어요" }).run(history, "강의 좀")
        assertEquals("인강 화면 열었어요", out)
        assertEquals(1, client.calls)
        assertEquals("assistant", history.last().role)
        assertEquals("인강 화면 열었어요", history.last().content)
    }

    private val routine = Action.RunRoutine("인강")

    @Test fun lockPolicyRunRoutineLikeOpen() {
        assertEquals(ALLOW, decide(routine, SecurityContext(), false))
        assertEquals(REQUIRE_UNLOCK, decide(routine, SecurityContext(locked = true), false))
        assertEquals(REQUIRE_UNLOCK, decide(routine, SecurityContext(locked = true, voiceVerified = true), false))
        assertEquals(CONFIRM, decide(routine, SecurityContext(locked = true, voiceVerified = true, styleOk = true), false))
    }
}
