package eve.core.memory

import eve.core.EveJson
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class MemoryTopic(val label: String) { PROFILE("프로필"), PEOPLE("사람"), HABITS("습관"), PREFS("취향"), CORRECTIONS("교정"), MISC("기타") }

@Serializable
enum class MemorySource { USER, AXIOM }

@Serializable
data class MemoryItem(
    val id: String,
    val topic: MemoryTopic,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
    val source: MemorySource = MemorySource.USER,
    val pinned: Boolean = false,
)

/** 사용자에 대한 장기 기억 전체. version은 나중에 엑시옴 동기화 기준. */
@Serializable
data class MemoryBook(val items: List<MemoryItem> = emptyList(), val version: Int = 1)

/** 주제를 가르는 낱말(위에서부터 첫 매치). 기억 고르기에서도 쓴다. */
internal val topicKeywords: Map<MemoryTopic, List<String>> = linkedMapOf(
    MemoryTopic.PROFILE to listOf("이름은", "내 이름", "호칭", "나이", "생일", "직업", "직장", "학교", "사는 곳", "말투"),
    MemoryTopic.PEOPLE to listOf(
        "엄마", "아빠", "어머니", "아버지", "누나", "언니", "형", "오빠", "동생", "친구", "남친", "여친", "남자친구", "여자친구",
        "아내", "남편", "와이프", "할머니", "할아버지", "선생님", "팀장", "동료",
    ),
    MemoryTopic.HABITS to listOf("매일", "아침", "저녁", "밤에", "출근", "퇴근", "주말", "평일", "항상", "보통", "시에"),
    MemoryTopic.PREFS to listOf("좋아", "싫어", "선호", "즐겨", "취향", "안 먹", "못 먹"),
)

object Memories {
    const val MAX_PER_TOPIC = 40
    const val MAX_LEN = 200

    fun add(
        book: MemoryBook,
        text: String,
        topic: MemoryTopic?,
        now: Long,
        source: MemorySource = MemorySource.USER,
        id: () -> String = { UUID.randomUUID().toString() },
    ): MemoryBook {
        val t = text.replace('\n', ' ').trim().take(MAX_LEN)
        if (t.isEmpty()) return book
        val tp = topic ?: classify(t)
        val old = book.items.firstOrNull { it.text.equals(t, ignoreCase = true) }
        val item = old?.copy(topic = tp, text = t, updatedAt = now, source = source)
            ?: MemoryItem(id(), tp, t, now, now, source)
        val items = book.items.filterNot { it.id == item.id } + item
        return book.copy(items = cap(items, tp))
    }

    private fun cap(items: List<MemoryItem>, topic: MemoryTopic): List<MemoryItem> {
        val over = items.count { it.topic == topic } - MAX_PER_TOPIC
        if (over <= 0) return items
        val drop = items.filter { it.topic == topic && !it.pinned }.sortedBy { it.updatedAt }.take(over).map { it.id }.toSet()
        return items.filterNot { it.id in drop }
    }

    fun remove(book: MemoryBook, query: String): Pair<MemoryBook, List<MemoryItem>> {
        val q = query.trim()
        if (q.isEmpty()) return book to emptyList()
        val (gone, kept) = book.items.partition { it.text.contains(q, ignoreCase = true) || q.contains(it.text, ignoreCase = true) }
        return book.copy(items = kept) to gone
    }

    /** 겹치는 기억 정리. 남길 문장이 이미 있으면 그 기억은 손대지 않는다(출처·고정 유지). */
    fun merge(book: MemoryBook, removeIds: Set<String>, text: String, topic: MemoryTopic, now: Long): MemoryBook {
        val kept = removeIds(book, removeIds)
        if (kept.items.any { it.text.equals(text.trim(), ignoreCase = true) }) return kept
        return add(kept, text, topic, now, MemorySource.AXIOM)
    }

    fun removeIds(book: MemoryBook, ids: Set<String>): MemoryBook = book.copy(items = book.items.filterNot { it.id in ids })

    fun setPinned(book: MemoryBook, id: String, pinned: Boolean): MemoryBook =
        book.copy(items = book.items.map { if (it.id == id) it.copy(pinned = pinned) else it })

    fun recall(book: MemoryBook, query: String, limit: Int = 10): List<MemoryItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val topic = MemoryTopic.entries.firstOrNull { it.label == q || it.name.equals(q, ignoreCase = true) }
        val words = tokens(q)
        return book.items
            .map { it to if ((topic != null && it.topic == topic) || it.text.contains(q, ignoreCase = true)) Int.MAX_VALUE else matchScore(it.text, words) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MemoryItem, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(limit).map { it.first }
    }

    /** 찾은 게 적을 때 AI가 뜻으로 골라 보게 함께 줄 나머지 기억(최근 것부터). */
    fun others(book: MemoryBook, found: List<MemoryItem>, limit: Int = 30): List<MemoryItem> =
        if (found.size >= ENOUGH) emptyList() else (book.items - found.toSet()).sortedByDescending { it.updatedAt }.take(limit)

    /** 지울 기억을 못 찾았을 때 보여 줄 비슷한 기억. 비슷한 것도 없으면 최근 것. */
    fun near(book: MemoryBook, query: String): List<String> =
        recall(book, query).ifEmpty { others(book, emptyList(), 15) }.map { it.text }

    /** 이만큼 찾았으면 나머지는 보여 주지 않는다. */
    internal const val ENOUGH = 3

    fun classify(text: String): MemoryTopic =
        topicKeywords.entries.firstOrNull { (_, words) -> words.any { text.contains(it) } }?.key ?: MemoryTopic.MISC

    /** 예전 한 줄 목록을 옮긴다. 순서를 시각으로 남긴다. */
    fun migrate(oldLines: List<String>, now: Long): MemoryBook {
        var b = MemoryBook()
        oldLines.map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, line ->
            b = add(b, line, null, now + i)
        }
        return b
    }

    fun encode(book: MemoryBook): String = EveJson.encodeToString(MemoryBook.serializer(), book)

    fun decode(json: String): MemoryBook? =
        runCatching { EveJson.decodeFromString(MemoryBook.serializer(), json) }.getOrNull()?.takeIf { it.version <= 1 }
}
