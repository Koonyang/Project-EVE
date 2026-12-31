package eve.core.memory

import eve.core.ChatMessage
import eve.core.FunctionCall
import eve.core.ToolCall
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CorrectionsTest {
    @Test fun detectsCorrections() {
        listOf(
            "아니 7시 말고 8시", "아니야 엄마 말고 아빠", "아니, 그거 아니고", "그게 아니라 내일이야",
            "틀렸어", "잘못 알아들었네", "8시라니까", "아까 진동이라고 했잖아", "그거 말고 다른 거",
        ).forEach { assertTrue(Corrections.isCorrection(it), it) }
    }

    @Test fun ignoresNormalTalk() {
        listOf(
            "아니 근데 오늘 날씨 어때", "내일 7시 알람", "엄마한테 문자해", "커피 추천해줘", "아니요", "아니",
            "잘 자", "다시 듣기", "오늘은 치킨 말고 피자 먹을래", "알람 맞추지 말고 일찍 일어나는 법만 알려줘",
        ).forEach { assertFalse(Corrections.isCorrection(it), it) }
    }

    @Test fun insteadOfCountsOnlyWhenItReplacesTheReply() {
        fun fixes(prev: String, text: String) = Corrections.noteFor(listOf(ChatMessage("assistant", prev)), text) != null
        assertTrue(fixes("내일 오전 7시 알람 맞췄어요.", "7시 말고 8시"))
        assertTrue(fixes("엄마한테 전화할게요.", "엄마 말고 아빠"))
        assertTrue(fixes("민지한테 전화할게요.", "민지말고 수지"))
        assertFalse(fixes("오늘 서울은 맑아요.", "오늘은 치킨 말고 피자 먹을래"))
        assertFalse(fixes("저녁은 치킨 어때요?", "치킨 말고 피자"))
    }

    @Test fun noteNeedsPreviousReply() {
        assertNull(Corrections.noteFor(emptyList(), "아니 8시"))
        assertNull(Corrections.noteFor(listOf(ChatMessage("assistant", "7시에 맞췄어요")), "내일 알람"))
    }

    @Test fun noteQuotesPreviousReplyAndUserFix() {
        val h = listOf(ChatMessage("user", "알람"), ChatMessage("assistant", "7시에 알람 맞췄어요."))
        val note = Corrections.noteFor(h, "아니 8시라니까")!!
        assertTrue(note.contains("7시에 알람 맞췄어요"))
        assertTrue(note.contains("아니 8시라니까"))
        assertTrue(note.length <= Memories.MAX_LEN)
    }

    @Test fun answeringTheDuplicateQuestionIsNotACorrection() {
        val asked = listOf(ChatMessage("assistant", "9,000원은 결제 문자로 이미 적혀 있어(김밥나라). 따로 적을까?"))
        assertNull(Corrections.noteFor(asked, "아니 같은 거야"))
    }

    @Test fun noteFitsLongText() {
        val h = listOf(ChatMessage("assistant", "가".repeat(500)))
        assertTrue(Corrections.noteFor(h, "아니 " + "나".repeat(500))!!.length <= Memories.MAX_LEN)
    }

    private fun call(name: String, args: String) =
        ChatMessage("assistant", "", toolCalls = listOf(ToolCall("c1", function = FunctionCall(name, args))))

    @Test fun detectsSavedCorrection() {
        assertTrue(Corrections.savedIn(listOf(call("remember", """{"fact":"알람은 8시","topic":"corrections"}"""))))
        assertTrue(Corrections.savedIn(listOf(call("remember", """{"fact":"x","topic":"CORRECTIONS"}"""))))
        assertFalse(Corrections.savedIn(listOf(call("remember", """{"fact":"x","topic":"prefs"}"""))))
        assertFalse(Corrections.savedIn(listOf(call("set_alarm", """{"topic":"corrections"}"""))))
        assertFalse(Corrections.savedIn(listOf(call("remember", "깨진 json"))))
        assertFalse(Corrections.savedIn(emptyList()))
    }

    @Test fun storedAsCorrectionsTopic() {
        val h = listOf(ChatMessage("assistant", "7시에 맞췄어요"))
        val b = Corrections.save(MemoryBook(), h, "아니 8시", now = 1L, id = { "x" })
        assertEquals(MemoryTopic.CORRECTIONS, b.items.single().topic)
        assertEquals(MemoryBook(), Corrections.save(MemoryBook(), emptyList(), "아니 8시", now = 1L))
    }
}
