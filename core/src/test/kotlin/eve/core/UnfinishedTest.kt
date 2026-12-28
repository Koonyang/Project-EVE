package eve.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnfinishedTest {
    private fun user(t: String) = ChatMessage("user", t)
    private fun calls(vararg names: String) =
        ChatMessage("assistant", "", toolCalls = names.map { ToolCall(it, function = FunctionCall(it, "{}")) })
    private fun result(id: String, t: String) = ChatMessage("tool", t, toolCallId = id)

    @Test fun doneWorkIsKept() {
        val h = listOf(user("문자"), calls("send_sms"), result("send_sms", "문자 보냄"))
        val k = assertNotNull(Unfinished.keep(h))
        assertEquals(listOf("문자 보냄"), k.done)
        assertEquals(h, k.history.dropLast(1))
        assertEquals("assistant", k.history.last().role)
        assertEquals("끊겼어요.\n\n여기까지는 했어요.\n· 문자 보냄", k.notice("끊겼어요."))
    }

    @Test fun nothingDoneIsDropped() {
        assertNull(Unfinished.keep(listOf(user("안녕"))))
        assertNull(Unfinished.keep(emptyList()))
        assertNull(Unfinished.keep(listOf(user("검색"), calls("web_search"), result("web_search", "결과"))))
        assertNull(Unfinished.keep(listOf(user("검색"), calls("web_search"))), "찾다가 멈춘 것")
        assertNull(Unfinished.keep(listOf(user("문자"), calls("send_sms"), result("send_sms", CANCELLED))))
    }

    /** 짝 없는 도구 호출이 남으면 서버가 다음 요청을 거절한다. */
    @Test fun openCallsGetAnswers() {
        val h = listOf(user("셋"), calls("log_entry", "send_sms", "set_timer"), result("log_entry", "적었어요."))
        val k = assertNotNull(Unfinished.keep(h))
        val tools = k.history.filter { it.role == "tool" }
        assertEquals(listOf("log_entry", "send_sms", "set_timer"), tools.map { it.toolCallId })
        assertEquals(listOf("적었어요.", Unfinished.UNKNOWN, Unfinished.NOT_STARTED), tools.map { it.content })
        assertTrue(k.maybe && k.done == listOf("적었어요."))
    }

    @Test fun earlierTurnsDoNotCount() {
        val h = listOf(user("문자"), calls("send_sms"), result("send_sms", "문자 보냄"), ChatMessage("assistant", "보냈어요"), user("안녕"))
        assertNull(Unfinished.keep(h))
    }
}
