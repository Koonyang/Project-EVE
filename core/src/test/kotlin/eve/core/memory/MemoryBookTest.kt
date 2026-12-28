package eve.core.memory

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MemoryBookTest {
    private var n = 0
    private val ids = { "id${n++}" }

    @Test fun addTrimsDedupesAcrossTopics() {
        var b = Memories.add(MemoryBook(), " 엄마 생일은 5월 ", MemoryTopic.MISC, now = 1, id = ids)
        b = Memories.add(b, "엄마 생일은 5월", MemoryTopic.PEOPLE, now = 9, id = ids)
        assertEquals(1, b.items.size)
        val it = b.items.single()
        assertEquals("엄마 생일은 5월", it.text)
        assertEquals(MemoryTopic.PEOPLE, it.topic)
        assertEquals(1, it.createdAt)
        assertEquals(9, it.updatedAt)
    }

    @Test fun addWithoutTopicClassifies() {
        val b = Memories.add(MemoryBook(), "민트초코 싫어함", null, now = 1, id = ids)
        assertEquals(MemoryTopic.PREFS, b.items.single().topic)
    }

    @Test fun addCapsPerTopicDroppingOldestUnpinned() {
        var b = Memories.add(MemoryBook(), "고정된 사람", MemoryTopic.PEOPLE, now = 0, id = ids)
        b = Memories.setPinned(b, b.items.single().id, true)
        b = Memories.add(b, "취향 하나", MemoryTopic.PREFS, now = 0, id = ids)
        for (i in 1..45) b = Memories.add(b, "사람 $i", MemoryTopic.PEOPLE, now = i.toLong(), id = ids)
        val people = b.items.filter { it.topic == MemoryTopic.PEOPLE }
        assertEquals(Memories.MAX_PER_TOPIC, people.size)
        assertTrue(people.any { it.text == "고정된 사람" })
        assertTrue(people.none { it.text == "사람 1" })
        assertTrue(people.any { it.text == "사람 45" })
        assertEquals(1, b.items.count { it.topic == MemoryTopic.PREFS })
    }

    @Test fun addTruncatesTo200AndIgnoresBlank() {
        var b = Memories.add(MemoryBook(), "가".repeat(300), MemoryTopic.MISC, now = 1, id = ids)
        assertEquals(200, b.items.single().text.length)
        b = Memories.add(b, "   ", MemoryTopic.MISC, now = 1, id = ids)
        assertEquals(1, b.items.size)
    }

    @Test fun removeBySubstringBothWays() {
        var b = Memories.add(MemoryBook(), "커피는 아이스 아메리카노", MemoryTopic.PREFS, now = 1, id = ids)
        b = Memories.add(b, "이름은 수현", MemoryTopic.PROFILE, now = 2, id = ids)
        val (kept, gone) = Memories.remove(b, "커피")
        assertEquals(listOf("이름은 수현"), kept.items.map { it.text })
        assertEquals(listOf("커피는 아이스 아메리카노"), gone.map { it.text })
        assertEquals(1, Memories.remove(b, "내 이름은 수현이야 이름은 수현").second.size)
    }

    @Test fun classifyKeywords() {
        assertEquals(MemoryTopic.PEOPLE, Memories.classify("엄마는 연락처에 어머니"))
        assertEquals(MemoryTopic.HABITS, Memories.classify("매일 아침 7시에 출근"))
        assertEquals(MemoryTopic.PREFS, Memories.classify("민트초코 싫어함"))
        assertEquals(MemoryTopic.PROFILE, Memories.classify("사용자 이름은 수현"))
        assertEquals(MemoryTopic.MISC, Memories.classify("보리는 고양이"))
    }

    @Test fun recallMatchesTextOrTopicLabel() {
        var b = MemoryBook()
        for (i in 1..12) b = Memories.add(b, "친구 $i", MemoryTopic.PEOPLE, now = i.toLong(), id = ids)
        b = Memories.add(b, "커피는 라떼", MemoryTopic.PREFS, now = 1, id = ids)
        assertEquals(10, Memories.recall(b, "사람").size)
        assertTrue(Memories.recall(b, "사람").all { it.topic == MemoryTopic.PEOPLE })
        assertEquals(listOf("커피는 라떼"), Memories.recall(b, "커피").map { it.text })
    }

    @Test fun recallMatchesWordsNotWholePhrase() {
        var b = MemoryBook()
        listOf("매운 거 못 먹음", "제주 여행은 겨울에 가고 싶어 함", "자전거는 빨간색").forEachIndexed { i, t -> b = Memories.add(b, t, MemoryTopic.MISC, now = i.toLong(), id = ids) }
        assertEquals(listOf("매운 거 못 먹음"), Memories.recall(b, "매운 음식").map { it.text })
        assertEquals(listOf("제주 여행은 겨울에 가고 싶어 함"), Memories.recall(b, "여행지 추천").map { it.text })
        // 겹치는 낱말이 없으면 나머지를 주고 AI가 뜻으로 고른다.
        val found = Memories.recall(b, "저녁 메뉴")
        assertEquals(emptyList(), found)
        assertEquals(3, Memories.others(b, found).size)
        assertTrue("- [기타] 매운 거 못 먹음" in recallText("저녁 메뉴", found, null, others = Memories.others(b, found)))
        assertEquals(emptyList(), Memories.others(b, b.items))
    }

    @Test fun migrateKeepsOrderAsTimestamps() {
        val b = Memories.migrate(listOf("이름은 수현", "", "엄마는 어머니"), now = 100)
        assertEquals(listOf("이름은 수현", "엄마는 어머니"), b.items.map { it.text })
        assertTrue(b.items[0].updatedAt < b.items[1].updatedAt)
    }

    @Test fun decodeCorruptOrFutureVersionIsNull() {
        assertNull(Memories.decode("{"))
        assertNull(Memories.decode("""{"items":[],"version":2}"""))
        val b = Memories.add(MemoryBook(), "이름은 수현", MemoryTopic.PROFILE, now = 1, id = ids)
        assertEquals(b, Memories.decode(Memories.encode(b)))
    }
}
