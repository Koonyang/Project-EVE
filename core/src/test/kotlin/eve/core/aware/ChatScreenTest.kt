package eve.core.aware

import eve.core.aware.ChatLine.Who.DATE
import eve.core.aware.ChatLine.Who.ME
import eve.core.aware.ChatLine.Who.OTHER
import eve.core.routine.UiNode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** 좌표는 실제 카톡 화면 캡처(너비 1080)에서 잰 것. */
class ChatScreenTest {
    private fun t(text: String, l: Int, top: Int, r: Int, b: Int = top + 50) =
        UiNode(text, null, null, "android.widget.TextView", false, false, false, intArrayOf(l, top, r, b))
    private fun screen(vararg msgs: UiNode, title: String = "신우", input: Boolean = true) = UiNode(
        null, null, null, "android.widget.FrameLayout", false, false, false, intArrayOf(0, 0, 1080, 2400), listOf(
            t(title, 150, 100, 300),
            UiNode(null, null, null, "androidx.recyclerview.widget.RecyclerView", false, true, false, intArrayOf(0, 200, 1080, 2200), msgs.toList()),
            UiNode("쓰는 중", null, null, "android.widget.EditText", true, false, false, intArrayOf(100, 2250, 900, 2350), editable = input)))
    private fun read(vararg msgs: UiNode, title: String = "신우") = ChatScreen.read(screen(*msgs, title = title), 1080)!!

    private val captured = arrayOf(
        t("2026년 12월 26일 토요일", 380, 210, 700),
        t("신우", 148, 260, 204),
        t("형 일요일에 이번주만 챌섭 이지 카링 2인 해볼 생각 있어?", 175, 320, 842, 430),
        t("내가 지금 이지 카링 100% 나와서 형이 한 50~60% 나와도 편하게 잡을 것 같아.", 175, 490, 852, 600),
        t("오후 12:40", 896, 610, 1018),
        t("뎃", 988, 700, 1024), t("1", 930, 710, 945),
        t("형 일요일에 보스 못 갈걸???", 553, 820, 1022),
        t("그때 길드 가입하면 24시간 이후에 일요일 밤임 ㅋㅋ", 342, 1050, 1022, 1150),
        t("오후 12:41", 177, 1130, 297),
        t("신우", 148, 1220, 204),
        t("그럼 평일에 가도 되고", 175, 1300, 530),
        t("오후 12:42", 588, 1330, 710),
    )

    @Test fun splitsSidesLikeTheScreenshot() {
        val c = read(*captured)
        assertEquals(listOf(DATE, OTHER, OTHER, ME, ME, ME, OTHER), c.lines.map { it.who })
        assertEquals("신우", c.party)
        assertTrue(ChatScreen.worthAsking(c))
        val text = ChatScreen.transcript(c)
        assertTrue(text.startsWith("[2026년 12월 26일 토요일]\n상대방: 형 일요일에"))
        assertTrue(text.endsWith("상대방: 그럼 평일에 가도 되고"))
        for (s in listOf("신우", "12:4", "쓰는 중", "나: 1")) assertFalse(s in text, s)
    }

    @Test fun hidesNamesAndNumbers() {
        val text = ChatScreen.transcript(read(t("민수", 148, 300, 204), t("신우랑 내일 와 010-1234-5678", 175, 360, 700), t("민수야 ㅇㅋ", 800, 500, 1022)))
        assertEquals("상대방: 상대방랑 내일 와 [전화번호]\n나: 상대방야 ㅇㅋ", text)
    }

    @Test fun numberOnlyMessageStays() =
        assertEquals("상대방: 몇 시?\n나: 7", ChatScreen.transcript(read(t("몇 시?", 175, 300, 300), t("7", 990, 400, 1020))))

    @Test fun asksOnlyWhenBothSpokeAboutADay() {
        val hi = t("내일 볼래?", 175, 300, 400)
        assertFalse(ChatScreen.worthAsking(read(hi)))
        assertTrue(ChatScreen.worthAsking(read(hi, t("ㅇㅋ", 950, 400, 1022))))
        assertFalse(ChatScreen.worthAsking(read(t("2026년 12월 26일 토요일", 380, 210, 700), t("밥 먹었어?", 175, 300, 400), t("ㅇㅇ", 950, 400, 1022))))
        for (s in listOf("토욜 ㄱ?", "담주에 봐", "24일 어때", "12/24 콜?"))
            assertTrue(ChatScreen.worthAsking(read(t(s, 175, 300, 400), t("ㅇㅋ", 950, 400, 1022))), s)
    }

    @Test fun onlyChatRooms() {
        assertNull(ChatScreen.read(screen(*captured, input = false), 1080))
        assertTrue(ChatScreen.isSecret(read(*captured, title = "비밀 채팅 신우")))
        assertFalse(ChatScreen.isSecret(read(*captured)))
    }
}
