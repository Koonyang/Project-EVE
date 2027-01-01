package eve.core

import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class AgentTest {
    private class FakeClient(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        var calls = 0
        var repeatLast: ChatMessage? = null
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            calls++
            return queue.removeFirstOrNull() ?: repeatLast!!
        }
    }

    private fun toolCall(id: String, name: String, args: String) =
        ChatMessage("assistant", toolCalls = listOf(ToolCall(id, function = FunctionCall(name, args))))

    @Test fun interpretIsTerminal() = runTest {
        val client = FakeClient(toolCall("c1", "interpret", """{"language":"영어"}"""))
        assertEquals("영어 통역 화면을 열었어요", Agent(client, { "영어 통역 화면을 열었어요" }).run(mutableListOf(), "영어 통역해줘"))
        assertEquals(1, client.calls)
        assertTrue(systemPrompt(ZonedDateTime.now(), Locale.KOREA).contains("통역해 달라고 하면 interpret"))
    }

    @Test fun compareReportAnswersRightAwayUnlessItCannotStart() = runTest {
        val call = toolCall("c1", "compare_report", """{"a":"버즈","b":"에어팟"}""")
        val started = FakeClient(call)
        assertEquals("비교를 시작했어요.", Agent(started, { "비교를 시작했어요." }).run(mutableListOf(), "버즈랑 에어팟 비교해줘"))
        assertEquals(1, started.calls)
        val failed = FakeClient(call, ChatMessage("assistant", "검색 키를 넣어 주세요"))
        assertEquals("검색 키를 넣어 주세요", Agent(failed, { "오류: 검색 키가 없음" }).run(mutableListOf(), "버즈랑 에어팟 비교해줘"))
        val more = FakeClient(call, ChatMessage("assistant", "비교도 시작하고 알람도 맞췄어요"))
        assertEquals("비교도 시작하고 알람도 맞췄어요", Agent(more, { "비교를 시작했어요." }).run(mutableListOf(), "버즈랑 에어팟 비교하고 7시 알람도 맞춰줘"))
    }

    @Test fun plainAnswer() = runTest {
        val history = mutableListOf<ChatMessage>()
        val out = Agent(FakeClient(ChatMessage("assistant", "안녕")), { "x" }).run(history, "hi")
        assertEquals("안녕", out)
        assertEquals(listOf("system", "user", "assistant"), history.map { it.role })
    }

    @Test fun correctionAddsHintToSystemPrompt() = runTest {
        val history = mutableListOf(ChatMessage("user", "알람"), ChatMessage("assistant", "7시에 맞췄어요"))
        Agent(FakeClient(ChatMessage("assistant", "8시 말이죠")), { "x" }).run(history, "아니 8시라니까")
        assertTrue(history[0].content!!.contains(CORRECTION_HINT))
        Agent(FakeClient(ChatMessage("assistant", "네")), { "x" }).run(history, "고마워")
        assertTrue(!history[0].content!!.contains(CORRECTION_HINT))
    }

    @Test fun executesToolThenAnswers() = runTest {
        val executed = mutableListOf<Action>()
        val client = FakeClient(
            toolCall("c1", "set_alarm", """{"hour":7,"minute":0}"""),
            ChatMessage("assistant", "7시 알람 맞췄어"),
        )
        val history = mutableListOf<ChatMessage>()
        val out = Agent(client, { executed += it; "완료" }).run(history, "7시 알람")
        assertEquals(listOf<Action>(Action.SetAlarm(7, 0, null, null)), executed)
        assertTrue(history.any { it.role == "tool" && it.toolCallId == "c1" && it.content == "완료" })
        assertEquals("7시 알람 맞췄어", out)
    }

    @Test fun badArgsReportedToModel() = runTest {
        var execCount = 0
        val client = FakeClient(toolCall("c1", "set_alarm", "{bad"), ChatMessage("assistant", "다시 말해줘"))
        val history = mutableListOf<ChatMessage>()
        Agent(client, { execCount++; "x" }).run(history, "알람")
        assertEquals(0, execCount)
        assertTrue(history.first { it.role == "tool" }.content!!.startsWith("오류"))
    }

    @Test fun executorExceptionReportedToModel() = runTest {
        val client = FakeClient(toolCall("c1", "call", """{"to":"1"}"""), ChatMessage("assistant", "실패했어"))
        val history = mutableListOf<ChatMessage>()
        Agent(client, { error("권한 없음") }).run(history, "전화")
        assertEquals("오류: 권한 없음", history.first { it.role == "tool" }.content)
    }

    @Test fun stopsAfterMaxSteps() = runTest {
        val client = FakeClient().apply { repeatLast = toolCall("c", "open_app", """{"name":"a"}""") }
        val out = Agent(client, { "ok" }).run(mutableListOf(), "loop")
        assertEquals(TOO_MANY_STEPS, out)
        assertEquals(11, client.calls) // 도구 10번 + 마무리 1번
    }

    @Test fun wrapsUpWithFindingsAtStepLimit() = runTest {
        val sent = mutableListOf<Pair<List<ChatMessage>, Int>>()
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
                sent += messages to tools.size
                return if (tools.isEmpty()) ChatMessage("assistant", "여기까지 찾았어요")
                else toolCall("c${sent.size}", "web_search", """{"query":"a"}""")
            }
        }
        val history = mutableListOf<ChatMessage>()
        assertEquals("여기까지 찾았어요", Agent(client, { "결과" }, maxSteps = 2).run(history, "찾아줘"))
        assertEquals(3, sent.size)
        assertTrue(sent.last().first[0].content!!.contains(WRAP_UP_HINT))
        assertTrue(!history[0].content!!.contains(WRAP_UP_HINT))
        assertEquals("여기까지 찾았어요", history.last().content)
    }

    @Test fun wrapUpFailureFallsBackToNotice() = runTest {
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage =
                if (tools.isEmpty()) throw ChatApiException("한도", code = 429)
                else toolCall("c", "open_app", """{"name":"a"}""")
        }
        assertEquals(TOO_MANY_STEPS, Agent(client, { "ok" }, maxSteps = 1).run(mutableListOf(), "x"))
    }

    @Test fun promptSendsLiveQuestionsToWebSearch() {
        val line = systemPrompt(ZonedDateTime.now(), Locale.KOREA).lines().single { it.contains("날씨, 뉴스") }
        assertTrue(line.contains("web_search로 직접 찾아서"))
    }

    @Test fun keepsSingleSystemMessageAcrossTurns() = runTest {
        val history = mutableListOf<ChatMessage>()
        val agent = Agent(FakeClient(ChatMessage("assistant", "a"), ChatMessage("assistant", "b")), { "x" })
        agent.run(history, "1"); agent.run(history, "2")
        assertEquals(1, history.count { it.role == "system" })
    }

    @Test fun promptContainsTime() {
        val p = systemPrompt(ZonedDateTime.parse("2026-12-11T09:05+09:00[Asia/Seoul]"), Locale.KOREA)
        assertTrue(p.contains("2026-12-11"))
        assertTrue(p.contains("find_contact"))
    }
}

class AgentFixesTest {
    private class Capturing : ChatClient {
        var last: List<ChatMessage>? = null
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            last = messages
            return ChatMessage("assistant", "ok")
        }
    }

    @Test fun refreshesSystemPromptEachRun() = runTest {
        var now = ZonedDateTime.parse("2026-12-11T09:00+09:00[Asia/Seoul]")
        val history = mutableListOf<ChatMessage>()
        val agent = Agent(Capturing(), { "x" }, clock = { now }, locale = Locale.KOREA)
        agent.run(history, "1")
        now = ZonedDateTime.parse("2026-12-12T15:00+09:00[Asia/Seoul]")
        agent.run(history, "2")
        assertTrue(history[0].content!!.contains("2026-12-12T15:00"), history[0].content)
        assertEquals(1, history.count { it.role == "system" })
    }

    @Test fun passesSnapshotNotLiveHistory() = runTest {
        val client = Capturing()
        val history = mutableListOf<ChatMessage>()
        Agent(client, { "x" }).run(history, "hi")
        kotlin.test.assertNotSame<List<ChatMessage>>(history, client.last!!)
    }
}

class AgentCompatTest {
    private class Recording(vararg replies: ChatMessage) : ChatClient {
        val queue = ArrayDeque(replies.toList())
        val sent = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            sent += messages
            return queue.removeFirst()
        }
    }

    @Test fun toolCallMessageGetsEmptyContentAndId() = runTest {
        val client = Recording(
            ChatMessage("assistant", toolCalls = listOf(ToolCall("", function = FunctionCall("set_timer", """{"seconds":5}""")))),
            ChatMessage("assistant", "됐어"),
        )
        Agent(client, { "ok" }).run(mutableListOf(), "타이머")
        val second = client.sent[1]
        val assistant = second.first { it.toolCalls != null }
        assertEquals("", assistant.content)
        val id = assistant.toolCalls!![0].id
        assertTrue(id.isNotBlank())
        assertEquals(id, second.first { it.role == "tool" }.toolCallId)
    }
}
