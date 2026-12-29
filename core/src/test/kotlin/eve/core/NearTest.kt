package eve.core

import eve.core.life.LifeBook
import eve.core.life.LifeDesk
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.memory.Memories
import eve.core.memory.MemoryBook
import eve.core.memory.MemoryItem
import eve.core.memory.MemoryTopic
import eve.core.perk.Barcode
import eve.core.perk.BarcodeDesk
import eve.core.perk.BarcodeShow
import eve.core.perk.Perk
import eve.core.perk.PerkBook
import eve.core.perk.PerkDesk
import eve.core.perk.PerkKind
import eve.core.routine.Routine
import eve.core.routine.noRoutine
import eve.core.routine.routineNamed
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

private val DAY = LocalDate.parse("2026-12-28")

/** 저장한 글자와 다르게 말했을 때. */
class NearTest {
    private fun perk(name: String, vararg places: String, code: Barcode? = null) = Perk(name, PerkKind.COUPON, name, "3천 원 할인", places.toList(), code = code)
    private val book = PerkBook(listOf(
        perk("배달의민족 쿠폰", "배달의민족"), perk("스타벅스 음료권", code = Barcode("CODE_128", "11112222")), perk("올리브영 쿠폰"), perk("올리브영 쿠폰 앱 전용"),
    ))
    private fun remove(t: String) = PerkDesk.run(book, Action.RemovePerk(t), DAY, 1) { "x" }

    @Test fun perkIsFoundByAnotherBrandName() {
        assertEquals("배달의민족 쿠폰", (book.perks - remove("배민 쿠폰").book!!.perks.toSet()).single().name)
        assertNull(remove("요기요 쿠폰").book)
        // 목록에서 본 이름을 그대로 부르면 그 이름이 든 다른 것이 있어도 고른다.
        assertEquals("올리브영 쿠폰", (book.perks - remove("올리브영 쿠폰").book!!.perks.toSet()).single().name)
    }

    @Test fun unknownPerkNameShowsWhatThereIs() {
        val out = remove("별다방 기프티콘")
        assertNull(out.book)
        assertTrue(out.reply.startsWith("오류") && "스타벅스 음료권" in out.reply && Near.asks(out.reply), out.reply)
        val why = assertIs<BarcodeShow.No>(BarcodeDesk.show(book, "별다방 기프티콘", DAY)).why
        assertTrue("스타벅스 음료권" in why && "올리브영" !in why && !Near.asks(why), why)
        assertTrue("1111" !in why && "1111" !in out.reply)
        val find = PerkDesk.run(PerkBook(listOf(perk("넷플릭스 할인권", "넷플릭스"))), Action.FindPerk("OTT"), DAY, 1) { "x" }.reply
        assertTrue("넷플릭스 할인권" in find, find)
    }

    @Test fun recordsAndMemoriesAreShownToo() {
        val life = LifeBook(listOf(LifeEntry("a", "2026-12-27", 1, LifeKind.SPEND, "아메리카노", 4500.0, "원")))
        fun edit(t: String) = LifeDesk.run(life, Action.EditLog(t, delete = true), DAY, 2) { "x" }
        val why = assertFailsWith<IllegalArgumentException> { edit("카페 간 거") }.message!!
        assertTrue("12/27 아메리카노 4,500원" in why, why)
        // 보여 준 글 그대로 다시 불러도 찾는다.
        assertTrue(edit("12/27 아메리카노 4,500원").book!!.entries.isEmpty())
        val memory = MemoryBook(listOf(MemoryItem("m", MemoryTopic.PREFS, "라떼를 좋아함", 1, 1)))
        assertEquals(listOf("라떼를 좋아함"), Memories.near(memory, "커피 취향"))
    }

    @Test fun routineNames() {
        fun r(name: String, vararg t: String) = Routine(name, name, t.toList(), "pkg", emptyList())
        val all = listOf(r("원신 출석", "출석체크"), r("인강 1강", "강의"), r("인강 2강"))
        assertEquals("원신 출석", routineNamed("원신", all)?.name)
        assertEquals("원신 출석", routineNamed("원신 출석 루틴", all)?.name)
        assertEquals("인강 1강", routineNamed("강의", all)?.name)
        assertNull(routineNamed("인강", all))
        assertNull(routineNamed("게임 보상", all))
        assertTrue("원신 출석" in noRoutine("게임 보상", all))
    }

    @Test fun contacts() {
        val all = listOf("이민수 팀장", "박과장", "최 서율", "김민수", "엄마").mapIndexed { i, n -> n to "010-0000-000$i" }
        for ((q, want) in listOf("팀장 이민수" to "이민수 팀장", "이민수팀장님" to "이민수 팀장", "박과장님" to "박과장", "박 과장" to "박과장", "최서율" to "최 서율", "최서율 씨" to "최 서율")) {
            assertEquals(want, ContactSearch.find(q, all).substringBefore(": "), q)
        }
        // 이름 일부만 겹치면 번호 없이 되묻게 한다.
        for (q in listOf("엄마친구", "민수 형")) ContactSearch.find(q, all).let { assertTrue(SimilarContacts.HINT in it && "0100" !in it, it) }
        assertEquals("'정우성'과 일치하는 연락처 없음", ContactSearch.find("정우성", all))
        val many = ContactSearch.find("김", List(8) { "김가$it" to "010$it" })
        assertEquals(6, many.lines().size)
        assertTrue("3개 더" in many)
    }

    /** 도구를 차례로 부르게 하고 실제로 실행된 동작을 돌려준다. */
    private suspend fun push(user: String, vararg calls: Pair<String, String>, run: (Action) -> String): List<Action> {
        val ran = mutableListOf<Action>()
        var i = 0
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage =
                calls.getOrNull(i++)?.let { (n, a) -> ChatMessage("assistant", null, listOf(ToolCall("c$i", function = FunctionCall(n, a)))) }
                    ?: ChatMessage("assistant", "스타벅스 음료권 말이에요?")
        }
        Agent(client, { a -> ran += a; run(a) }).run(mutableListOf(), user)
        return ran
    }

    private fun drop(t: String) = "remove_perk" to """{"target":"$t"}"""
    private val desk = { a: Action -> PerkDesk.run(book, a as Action.Perks, DAY, 1) { "x" }.reply }

    @Test fun guessIsNotRemovedBeforeAsking() = runTest {
        assertEquals(1, push("별다방 기프티콘 썼어", drop("별다방 기프티콘"), drop("스타벅스 음료권"), run = desk).size)
        // AI가 이름을 잘못 옮겼다가 사용자가 말한 이름으로 고쳐 부르는 것은 짐작이 아니다.
        assertEquals(2, push("스타벅스 음료권 썼어", drop("스벅 커피"), drop("스타벅스 음료권"), run = desk).size)
    }

    @Test fun missingRoutineIsRetriedByAi() = runTest {
        val all = listOf(Routine("r", "원신 출석", emptyList(), "pkg", emptyList()))
        val ran = push("게임 보상 받아 줘", "run_routine" to """{"name":"게임 보상"}""", "run_routine" to """{"name":"원신 출석"}""") { a ->
            (a as Action.RunRoutine).name.let { if (routineNamed(it, all) == null) noRoutine(it, all) else "열었어요" }
        }
        assertEquals(2, ran.size)
    }
}
