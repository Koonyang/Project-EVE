package eve.core

/**
 * AI의 답을 끝까지 못 받은 차례(연결 끊김, 중지)를 정리한다. 폰에 이미 한 일이 있으면 기록을 남겨야
 * AI가 잊고 같은 문자나 지출을 두 번 처리하지 않는다. 한 일이 없으면 그 차례는 통째로 버린다.
 */
object Unfinished {
    /** 실행하다 멈춰 결과를 모르는 도구. */
    const val UNKNOWN = "실행 중에 멈춤. 됐는지 알 수 없음"
    const val NOT_STARTED = "멈춰서 실행하지 않음"

    /** @param done 사용자에게 보여 줄, 이미 한 일들. [maybe]는 하다 멈춰 됐는지 모르는 일이 있는지. */
    class Kept(val history: List<ChatMessage>, val done: List<String>, val maybe: Boolean) {
        /** 화면에 보일 안내. [why]는 답을 못 받은 까닭. */
        fun notice(why: String): String = buildList {
            add(why)
            if (done.isNotEmpty()) add("여기까지는 했어요.\n" + done.joinToString("\n") { "· $it" })
            if (maybe) add("하던 일은 됐는지 확인해 주세요.")
        }.joinToString("\n\n")
    }

    /** @param history 끝나지 못한 차례까지 담긴 대화 기록. 이어 갈 기록을 돌려주고, 한 일이 없으면 null. */
    fun keep(history: List<ChatMessage>): Kept? {
        val start = history.indexOfLast { it.role == "user" }
        if (start < 0) return null
        val turn = history.drop(start)
        val results = turn.filter { it.role == "tool" }.associate { it.toolCallId to it.content.orEmpty() }
        val calls = turn.flatMap { it.toolCalls.orEmpty() }
        val open = calls.filter { it.id !in results }
        // 도구는 차례로 실행하므로 결과가 없는 첫 번째가 하던 일이다.
        val running = open.firstOrNull()?.takeIf { it.function.name !in ClaimCheck.LOOKUPS }
        val done = calls.mapNotNull { c ->
            results[c.id]?.takeIf { ClaimCheck.acted(c.function.name, it) }?.let(::short)
        }
        if (done.isEmpty() && running == null) return null
        val filled = history + open.map { ChatMessage("tool", if (it === running) UNKNOWN else NOT_STARTED, toolCallId = it.id) }
        return Kept(filled + ChatMessage("assistant", NOTE), done, running != null)
    }

    private fun short(result: String): String {
        val line = result.trim().lineSequence().first()
        return if (line.length > 80) line.take(80) + "…" else line
    }

    private const val NOTE = "답을 마치기 전에 끊겼어. 위에서 성공한 일은 이미 된 것이니 다시 하지 않고, 남은 일만 이어서 할게."
}
