package eve.core.memory

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MemorySelectorTest {
    private var n = 0
    private fun book(vararg xs: Pair<MemoryTopic, String>): MemoryBook {
        var b = MemoryBook()
        xs.forEachIndexed { i, (t, s) -> b = Memories.add(b, s, t, now = i.toLong(), id = { "id${n++}" }) }
        return b
    }

    @Test fun alwaysIncludesProfileAndCorrections() {
        val b = book(MemoryTopic.PROFILE to "사용자 이름은 수현", MemoryTopic.CORRECTIONS to "알람은 진동으로", MemoryTopic.PEOPLE to "엄마는 어머니")
        val s = selectMemories(b, "안녕", budget = 27)
        assertEquals(setOf("사용자 이름은 수현", "알람은 진동으로"), s.items.map { it.text }.toSet())
        assertEquals(mapOf(MemoryTopic.PEOPLE to 1), s.more)
    }

    @Test fun particleUtteranceMatchesItem() {
        val b = book(MemoryTopic.PEOPLE to "엄마는 연락처에 '어머니'로 저장됨", MemoryTopic.PREFS to "커피는 라떼")
        assertEquals("엄마는 연락처에 '어머니'로 저장됨", selectMemories(b, "엄마한테 늦는다고 문자해").items.first().text)
    }

    @Test fun recentTurnsScoreLower() {
        val b = book(MemoryTopic.MISC to "보리는 고양이", MemoryTopic.MISC to "자전거는 빨간색")
        val s = selectMemories(b, "자전거 어디 뒀지", recent = listOf("보리 밥 줬어"))
        assertEquals(listOf("자전거는 빨간색", "보리는 고양이"), s.items.map { it.text })
    }

    @Test fun topicWordBonus() {
        val b = book(MemoryTopic.PEOPLE to "동생 생일은 3월 2일", MemoryTopic.PREFS to "생일 케이크는 초코")
        val s = selectMemories(b, "동생 생일 언제야")
        assertEquals(listOf("동생 생일은 3월 2일", "생일 케이크는 초코"), s.items.map { it.text })
    }

    @Test fun respectsBudget() {
        var b = MemoryBook()
        for (i in 0 until 40) b = Memories.add(b, "사과 ${i.toString().padStart(3, '0')} " + "가".repeat(42), MemoryTopic.MISC, now = i.toLong(), id = { "x${n++}" })
        val s = selectMemories(b, "사과", budget = 1500)
        assertTrue(s.items.sumOf { it.text.length + 3 } <= 1500)
        assertTrue(s.items.isNotEmpty())
        assertEquals(40 - s.items.size, s.more[MemoryTopic.MISC])
    }

    @Test fun promptFormat() {
        val b = book(MemoryTopic.PROFILE to "사용자 이름은 수현", MemoryTopic.PEOPLE to "엄마는 어머니", MemoryTopic.PEOPLE to "친구는 민지", MemoryTopic.HABITS to "매일 7시 기상")
        assertEquals(
            "사용자에 대해 기억하는 것:\n- 사용자 이름은 수현\n그 밖에 기억 있음: 사람 2, 습관 1 (필요하면 recall_memory)",
            selectMemories(b, "안녕", budget = 14).toPrompt(),
        )
        assertEquals("", selectMemories(MemoryBook(), "안녕").toPrompt())
    }

    @Test fun unrelatedMemoriesFillLeftoverRoom() {
        val b = book(MemoryTopic.PREFS to "매운 거 못 먹음", MemoryTopic.MISC to "자전거는 빨간색", MemoryTopic.MISC to "우산은 현관에")
        val s = selectMemories(b, "우산 어디 있지")
        assertEquals(listOf("우산은 현관에", "자전거는 빨간색", "매운 거 못 먹음"), s.items.map { it.text })
        assertTrue(s.more.isEmpty())
    }

    @Test fun defaultBudgetIs6000() {
        var b = MemoryBook()
        for (i in 0 until 40) b = Memories.add(b, "$i ".padEnd(197, '가'), MemoryTopic.MISC, now = i.toLong(), id = { "y${n++}" })
        assertEquals(30, selectMemories(b, "안녕").items.size)
    }
}
