package eve.core.memory

data class MemorySelection(val items: List<MemoryItem>, val more: Map<MemoryTopic, Int>)

private val ALWAYS = setOf(MemoryTopic.PROFILE, MemoryTopic.CORRECTIONS)
private val splitter = Regex("[\\s\\p{P}\\p{S}]+")
private val particles = listOf("으로", "에게", "한테", "은", "는", "이", "가", "을", "를", "의", "에", "도", "로", "와", "과", "랑")

private fun tokens(text: String): Set<String> = text.split(splitter).mapNotNull { w ->
    val p = particles.firstOrNull { w.endsWith(it) && w.length - it.length >= 2 }
    (if (p != null) w.dropLast(p.length) else w).takeIf { it.length >= 2 }
}.toSet()

private fun cost(i: MemoryItem) = i.text.length + 3

/** 이번 요청에 넣을 기억을 고른다. AI 호출 없음. */
fun selectMemories(book: MemoryBook, utterance: String, recent: List<String> = emptyList(), budget: Int = 1500): MemorySelection {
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
        .filter { it.second > 0 }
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
