package eve.core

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
