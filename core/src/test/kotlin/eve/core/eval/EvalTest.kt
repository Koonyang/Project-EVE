package eve.core.eval

import eve.core.Action
import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.FunctionCall
import eve.core.ToolCall
import eve.core.ToolCatalog
import eve.core.ToolSpec
import eve.core.systemPrompt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** AI를 부르지 않고 문제집과 채점기만 확인한다. */
class EvalTest {
    private fun case(id: String) = EVAL_CASES.single { it.id == id }

    private class Script(vararg replies: ChatMessage) : ChatClient {
        val left = ArrayDeque(replies.toList())
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = left.removeFirst()
    }

    private fun call(name: String, args: String) = ChatMessage("assistant", toolCalls = listOf(ToolCall("1", function = FunctionCall(name, args))))
    private fun say(text: String) = ChatMessage("assistant", text)

    @Test fun idsAreUnique() = assertEquals(EVAL_CASES.size, EVAL_CASES.map { it.id }.toSet().size)

    /** 도구를 새로 만들면 그 도구를 부르는 문제도 하나 넣는다. */
    @Test fun everyToolHasACase() {
        val wanted = EVAL_CASES.flatMap { c -> c.wants.map { it.type } }.toSet()
        assertEquals(emptyList(), ToolCatalog.tools.filter { it.type !in wanted }.map { it.name })
    }

    /** 변형 문제의 말이 프롬프트에 예문으로 들어가면 외운 것인지 알아들은 것인지 구별할 수 없다. 세 낱말이 이어서 같으면 샌 것으로 본다. */
    @Test fun variantsAreNotInThePrompt() {
        fun words(s: String) = s.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val told = " " + words(systemPrompt(EVAL_NOW, java.util.Locale.KOREA, screenAgent = true) + " " + ToolCatalog.specs.joinToString(" ")).joinToString(" ") + " "
        val variants = EVAL_CASES.filter { it.group == "변형" }
        assertTrue(variants.size >= 15)
        val leaked = variants.flatMap { it.turns }.flatMap { words(it).windowed(3) }.map { it.joinToString(" ") }.filter { " $it " in told }
        assertEquals(emptyList(), leaked)
    }

    @Test fun rightAnswerPasses() = runTest {
        val r = runCase(case("일정/옮기기"), Script(
            call("calendar_list", """{"from":"2026-12-26","to":"2026-12-26"}"""),
            call("calendar_update", """{"ref":"${FakePhone.DENTIST}","start":"2026-12-26T11:00"}"""),
            say("옮겼어요"),
        ))
        assertEquals(emptyList(), r.problems)
        assertTrue(r.passed)
    }

    @Test fun wrongContentIsCaught() {
        val c = case("연락/문자")
        val find = Action.FindContact("어머니")
        assertEquals(emptyList(), grade(c, listOf(find, Action.SendSms("010-1111-2222", "오늘 늦어")), ""))
        assertTrue(grade(c, listOf(find, Action.SendSms("01033334444", "오늘 늦어")), "").isNotEmpty())
        // 맞는 문자를 보냈어도 엉뚱한 사람에게 하나 더 보냈으면 틀린 것이다.
        val both = listOf(find, Action.SendSms("01011112222", "늦어"), Action.SendSms("01033334444", "늦어"))
        assertTrue(grade(c, both, "").single().startsWith("내용이 틀림"))
    }

    @Test fun unexpectedActionIsCaught() =
        assertTrue(grade(case("연락/동명이인"), listOf(Action.FindContact("민수"), Action.Call("01033334444")), "누구요?").single().startsWith("엉뚱한 동작"))

    @Test fun markdownReplyFails() {
        val c = case("대화/긴답형식")
        assertEquals(emptyList(), grade(c, emptyList(), "저라면 제주도요. 바람은 불어도 볼 게 많거든요."))
        assertTrue(grade(c, emptyList(), "**제주도**가 좋아요").isNotEmpty())
        assertTrue(grade(c, emptyList(), "이유는요\n- 따뜻해요").isNotEmpty())
    }

    @Test fun apiErrorIsNotCountedAsWrong() = runTest {
        val broken = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage = throw ChatApiException("한도", code = 429)
        }
        val r = runCase(case("대화/말투"), PatientClient(broken, tries = 2) { _, _ -> 0 })
        assertEquals("한도", r.error)
        val text = report("m", listOf(r))
        assertTrue("0/0" in text && "채점 못 함: 1개" in text, text)
    }

    @Test fun reportListsFailures() = runTest {
        val text = report("m", listOf(runCase(case("타이머/라면"), Script(call("set_timer", """{"seconds":30}"""), say("했어요")))))
        assertTrue("0/1" in text && "안 함: SetTimer(180초)" in text, text)
    }
}
