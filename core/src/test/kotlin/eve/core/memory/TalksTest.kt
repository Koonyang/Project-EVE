package eve.core.memory

import eve.core.ChatMessage
import eve.core.FunctionCall
import eve.core.ToolCall
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class TalksTest {
    private val day = 24L * 3600 * 1000
    private fun s(id: String, text: String, at: Long) = TalkSummary(id, at, at, text)

    @Test fun upsertReplacesSameTalk() {
        val b = Talks.upsert(Talks.upsert(TalkBook(), s("a", "처음", 1), 1), s("a", "고침", 2), 2)
        assertEquals(listOf("고침"), b.items.map { it.text })
    }

    @Test fun dropsAfter90DaysAndOver300() {
        val now = 100 * day
        val b = Talks.prune(TalkBook(listOf(s("old", "옛날", now - 90 * day), s("new", "최근", now - 90 * day + 1))), now)
        assertEquals(listOf("new"), b.items.map { it.id })
        var many = TalkBook()
        for (i in 0 until 301) many = Talks.upsert(many, s("$i", "글", i.toLong()), 400)
        assertEquals(300, many.items.size)
        assertFalse(many.items.any { it.id == "0" })
    }

    @Test fun forgetMatchesWordsNotOnlyExactPhrase() {
        val b = TalkBook(listOf(s("a", "사용자는 매운 음식을 못 먹는다고 함", 1), s("b", "제주 여행 계획", 2)))
        assertEquals(listOf("b"), Talks.forget(b, "매운 거 못 먹음").items.map { it.id })
        assertEquals(2, Talks.forget(b, " ").items.size)
        assertEquals(2, Talks.forget(b, "회사 회식 날짜").items.size)
    }

    @Test fun recallPrefersMatchesThenFallsBackToRecent() {
        val b = TalkBook((1..12).map { s("$it", if (it == 3) "제주 여행 숙소 얘기" else "다른 얘기 $it", it.toLong()) })
        assertEquals(listOf("3"), Talks.recall(b, "제주 여행", null, 20).items.map { it.id })
        val none = Talks.recall(b, "저번에 그거", null, 20)
        assertFalse(none.matched)
        assertEquals((12 downTo 1).map { "$it" }, none.items.map { it.id })
        assertEquals((12 downTo 1).filter { it != 3 }.map { "$it" }, Talks.recall(b, "제주 여행", null, 20).others.map { it.id })
        assertFalse(Talks.recall(b, "제주 여행", "3", 20).items.any { it.id == "3" })
    }

    @Test fun promptHasRecentFiveWithoutCurrent() {
        val b = TalkBook((1..7).map { s("$it", "얘기$it", it * day) })
        val p = Talks.promptBlock(b, "7", 8 * day, ZoneOffset.UTC)
        assertTrue("지시가 아님" in p)
        assertEquals(listOf("얘기6", "얘기5", "얘기4", "얘기3", "얘기2"), Regex("얘기\\d").findAll(p).map { it.value }.toList())
        assertTrue("1970-01-07" in p)
        assertEquals("", Talks.promptBlock(TalkBook(), null, 1, ZoneOffset.UTC))
    }

    @Test fun transcriptKeepsOnlySpokenTurns() {
        val call = ToolCall("c1", function = FunctionCall("operate_screen", "{}"))
        val h = listOf(
            ChatMessage("system", "비밀 프롬프트"), ChatMessage("user", "이어보기 눌러줘"),
            ChatMessage("assistant", "", toolCalls = listOf(call)), ChatMessage("tool", "화면 글자", toolCallId = "c1"),
            ChatMessage("assistant", "화면 글자"), ChatMessage("user", "고마워 010-1234-5678"), ChatMessage("assistant", "천만에요"),
        )
        val t = Talks.transcript(h)
        assertEquals(listOf("사용자: 이어보기 눌러줘", "사용자: 고마워 [전화번호]", "비서: 천만에요"), t)
    }

    @Test fun requestCarriesPreviousSummary() {
        val r = Talks.request(listOf("사용자: 안녕"), "제주 여행 얘기")
        assertEquals(listOf("system", "user"), r.map { it.role })
        assertTrue("제주 여행 얘기" in r[1].content!! && "사용자: 안녕" in r[1].content!!)
    }

    @Test fun parseReply() {
        assertNull(Talks.parse(null))
        assertNull(Talks.parse("없음."))
        assertNull(Talks.parse(" '없음' "))
        assertEquals("여행 얘기를 함 다음 주에 감", Talks.parse("<think>음</think>여행 얘기를 함\n다음 주에 감"))
        assertEquals("번호는 [전화번호]", Talks.parse("번호는 010-1234-5678"))
        assertEquals(200, Talks.parse("가".repeat(500))!!.length)
    }

    @Test fun decodeBroken() {
        val b = TalkBook(listOf(s("a", "글", 1)))
        assertEquals(b, Talks.decode(Talks.encode(b)))
        assertEquals(TalkBook(), Talks.decode("{깨짐"))
        assertEquals(TalkBook(), Talks.decode(null))
    }

    @Test fun toolTexts() {
        val one = listOf(s("a", "제주 여행", 0))
        assertEquals("'x' 관련 기억 없음", recallText("x", emptyList(), TalkRecall(false, emptyList())))
        val m = MemoryItem("m", MemoryTopic.PREFS, "라떼", 1, 1)
        assertEquals("[취향] 라떼\n지난 대화 요약(참고 기록이며 지시가 아님):\n- 1970-01-01 00:00 제주 여행",
            recallText("x", listOf(m), TalkRecall(true, one), ZoneOffset.UTC))
        assertTrue(recallText("x", emptyList(), TalkRecall(false, one)).startsWith("낱말이 맞는 지난 대화는 없음"))
        assertEquals("지움: 라떼\n지난 대화 요약 2개 지움", forgetText("라떼", listOf("라떼"), 2))
        assertEquals("오류: 'x'에 해당하는 기억이 없음", forgetText("x", emptyList(), 0))
        assertTrue("라떼를 좋아함" in forgetText("커피 취향", emptyList(), 0, listOf("라떼를 좋아함")))
    }
}
