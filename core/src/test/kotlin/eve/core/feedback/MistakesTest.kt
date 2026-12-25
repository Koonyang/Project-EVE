package eve.core.feedback

import eve.core.ChatMessage
import eve.core.FunctionCall
import eve.core.ToolCall
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MistakesTest {
    private fun user(t: String) = ChatMessage("user", t)
    private fun bot(t: String) = ChatMessage("assistant", t)
    private fun turn(said: String, args: String, result: String, reply: String) = listOf(
        user(said),
        ChatMessage("assistant", "", toolCalls = listOf(ToolCall("a", function = FunctionCall("set_alarm", args)))),
        ChatMessage("tool", result, toolCallId = "a"),
        bot(reply),
    )
    private val talk = listOf(ChatMessage("system", "비밀 프롬프트")) +
        listOf(user("하나"), bot("일"), user("둘"), bot("이"), user("셋"), bot("삼")) +
        turn("8시 알람", """{"hour":7}""", "맞춤", "7시에 맞췄어요")

    private fun capture(h: List<ChatMessage> = talk, id: String = "m") =
        Mistakes.capture(h, at = 0L, model = "모델", note = null, version = "1.0", id = id)!!

    @Test fun capturesOnlyTheLastTurnAndTwoBefore() {
        val m = capture()
        assertEquals("8시 알람", m.said)
        assertEquals("7시에 맞췄어요", m.reply)
        assertEquals(listOf(MistakeStep("set_alarm", """{"hour":7}""", "맞춤")), m.steps)
        assertEquals(listOf("나: 둘", "빌레: 이", "나: 셋", "빌레: 삼"), m.before)
    }

    @Test fun nothingToCapture() = assertNull(Mistakes.capture(emptyList(), 0L, "", null, ""))

    @Test fun longTextIsCut() {
        val m = capture(turn("말", "{}", "가".repeat(5000), "답"))
        assertTrue(m.steps.single().result.length <= Mistakes.MAX_TEXT + 1)
    }

    @Test fun pressingTwiceTakesItBack() {
        val m = capture()
        val on = Mistakes.toggle(MistakeBook(), m)
        assertEquals(listOf(m), on.items)
        assertEquals(emptyList(), Mistakes.toggle(on, m).items)
    }

    @Test fun autoKeepsTheFirstFix() {
        val m = capture()
        val once = Mistakes.addAuto(MistakeBook(), m, "아니 8시")
        assertEquals("아니 8시" to true, once.items.single().let { it.fix to it.auto })
        assertEquals(once, Mistakes.addAuto(once, m, "아니 8시라니까"))
    }

    /** 이미 버튼으로 담은 답이면 '자동'으로 바꾸지 않고 고친 말만 보탠다. */
    @Test fun autoAddsTheFixToAPressedOne() {
        val m = capture()
        val got = Mistakes.addAuto(Mistakes.toggle(MistakeBook(), m), m, "아니 8시").items.single()
        assertEquals("아니 8시" to false, got.fix to got.auto)
    }

    @Test fun keepsTheNewestFifty() {
        val b = (1..60).fold(MistakeBook()) { b, i -> Mistakes.toggle(b, capture(id = "$i")) }
        assertEquals(50, b.items.size)
        assertEquals("60" to "11", b.items.first().id to b.items.last().id)
    }

    @Test fun formatHidesNumbersButNotNames() {
        val m = capture(turn("민수한테 문자", """{"to":"01012345678"}""", "010-1234-5678로 보냄", "보냈어요")).copy(auto = true, fix = "아니 지수")
        val t = Mistakes.format(listOf(m), ZoneOffset.UTC)
        assertFalse("1234" in t, t)
        for (s in listOf("민수", "아니 지수", "자동", "set_alarm", "모델", "1970-01-01 (목) 00:00")) assertTrue(s in t, "$s\n$t")
        assertFalse("비밀 프롬프트" in t)
    }

    @Test fun savedAndBrokenFiles() {
        val b = Mistakes.toggle(MistakeBook(), capture())
        assertEquals(b, Mistakes.decode(Mistakes.encode(b)))
        assertEquals(MistakeBook(), Mistakes.decode("깨진 파일"))
        assertEquals(MistakeBook(), Mistakes.decode(null))
    }
}
