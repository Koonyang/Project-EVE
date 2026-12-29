package eve.core.memory

data class MemorySelection(val items: List<MemoryItem>, val more: Map<MemoryTopic, Int>)

private val ALWAYS = setOf(MemoryTopic.PROFILE, MemoryTopic.CORRECTIONS)
private val splitter = Regex("[\\s\\p{P}\\p{S}]+")
private val particles = listOf("으로", "에게", "한테", "은", "는", "이", "가", "을", "를", "의", "에", "도", "로", "와", "과", "랑")

internal fun tokens(text: String): Set<String> = text.split(splitter).mapNotNull { w ->
    val p = particles.firstOrNull { w.endsWith(it) && w.length - it.length >= 2 }
    (if (p != null) w.dropLast(p.length) else w).takeIf { it.length >= 2 }
}.toSet()

/**
 * 찾는 낱말과 얼마나 맞는지. 낱말이 그대로 있으면 2점, 앞 두 글자만 같으면("여행지"와 "여행") 1점.
 * 말이 다른데 뜻이 같은 것("맛집"과 "매운 거 못 먹음")은 여기서 못 잡고, [recallText]가 나머지도 보여 줘서 AI가 고른다.
 */
internal fun matchScore(text: String, words: Set<String>): Int = words.sumOf { w ->
    when {
        text.contains(w, ignoreCase = true) -> 2
        w.length >= 3 && text.contains(w.take(2), ignoreCase = true) -> 1
        else -> 0
    }.toInt()
}

private fun cost(i: MemoryItem) = i.text.length + 3

/** 이번 요청에 넣을 기억을 고른다. 관련 있는 것부터 담고, 남는 자리는 최근 것으로 채운다. AI 호출 없음. */
fun selectMemories(book: MemoryBook, utterance: String, recent: List<String> = emptyList(), budget: Int = 6000): MemorySelection {
    val recentText = recent.joinToString(" ")
    val chosen = mutableListOf<MemoryItem>()
    var used = 0
    fun take(i: MemoryItem) {
        if (used + cost(i) <= budget) { chosen += i; used += cost(i) }
    }
    book.items.filter { it.topic in ALWAYS }.sortedByDescending { it.updatedAt }.forEach(::take)
    book.items.filter { it.topic !in ALWAYS }
        .map { item ->
            val t = tokens(item.text)
            var score = 0
            if (t.any { utterance.contains(it) }) score += 2
            if (t.any { recentText.contains(it) }) score += 1
            if (topicKeywords[item.topic].orEmpty().any { utterance.contains(it) }) score += 1
            item to score
        }
        .sortedWith(compareByDescending<Pair<MemoryItem, Int>> { it.second }.thenByDescending { it.first.updatedAt })
        .forEach { take(it.first) }
    val ids = chosen.map { it.id }.toSet()
    val more = book.items.filterNot { it.id in ids }.groupingBy { it.topic }.eachCount()
    return MemorySelection(chosen, MemoryTopic.entries.mapNotNull { t -> more[t]?.let { t to it } }.toMap())
}

fun MemorySelection.toPrompt(): String {
    if (items.isEmpty() && more.isEmpty()) return ""
    val sb = StringBuilder("사용자에 대해 기억하는 것:")
    items.forEach { sb.append("\n- ").append(it.text) }
    if (more.isNotEmpty()) {
        sb.append("\n그 밖에 기억 있음: ")
            .append(more.entries.joinToString(", ") { "${it.key.label} ${it.value}" })
            .append(" (필요하면 recall_memory)")
    }
    return sb.toString()
}
