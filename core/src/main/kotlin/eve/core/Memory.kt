package eve.core

/** 사용자에 대한 장기 기억(한 줄짜리 사실 목록). 저장은 앱이 맡는다. */
object MemoryList {
    const val MAX_ITEMS = 60
    const val MAX_LEN = 200

    /** 같은 내용이 이미 있으면 그대로, 넘치면 가장 오래된 것부터 버린다. */
    fun add(list: List<String>, fact: String): List<String> {
        val f = fact.replace('\n', ' ').trim().take(MAX_LEN)
        if (f.isEmpty()) return list
        val rest = list.filterNot { it.equals(f, ignoreCase = true) }
        return (rest + f).takeLast(MAX_ITEMS)
    }

    /** query가 들어간 항목을 지운다. 지운 것들을 함께 돌려준다. */
    fun remove(list: List<String>, query: String): Pair<List<String>, List<String>> {
        val q = query.trim()
        if (q.isEmpty()) return list to emptyList()
        val (gone, kept) = list.partition { it.contains(q, ignoreCase = true) || q.contains(it, ignoreCase = true) }
        return kept to gone
    }
}

/**
 * 대화가 길어지면 오래된 턴부터 잘라 요청 크기와 무료 한도를 아낀다.
 * system 메시지는 남기고, 도구 결과가 짝 없이 남지 않도록 user 메시지 경계에서 자른다.
 */
fun trimHistory(history: MutableList<ChatMessage>, maxMessages: Int = 40) {
    val start = if (history.firstOrNull()?.role == "system") 1 else 0
    if (history.size - start <= maxMessages) return
    val cutTarget = history.size - maxMessages
    val cut = (cutTarget until history.size).firstOrNull { history[it].role == "user" } ?: return
    if (cut > start) history.subList(start, cut).clear()
}
