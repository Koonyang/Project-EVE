package eve.core.voice

/**
 * 쓰이는 중인 답에서 다 쓴 문장부터 떼어 읽게 한다. 첫 문장은 짧아도 바로 내보내고(첫마디를 빨리),
 * 그 뒤는 토막토막 끊기지 않게 어느 정도 모아서 내보낸다.
 */
class SentenceFeed(private val minChars: Int = 40) {
    private var full = ""
    private var taken = 0
    private var started = false

    /** 지금까지 쓴 글 전체를 받아, 새로 읽을 조각을 돌려준다. */
    fun draft(text: String): List<String> {
        follow(text)
        val end = lastBoundary(text)
        if (end <= taken || (started && end - taken < minChars)) return emptyList()
        return take(end)
    }

    /** 답이 끝났다. 남은 글을 모두 돌려주고 다음 답을 받을 준비를 한다. */
    fun finish(text: String): List<String> {
        follow(text)
        return take(text.length).also { reset() }
    }

    /** 지금까지 쓴 건 답이 아니다. */
    fun reset() {
        full = ""
        taken = 0
        started = false
    }

    /** 이미 읽으라고 내보낸 부분이 달라졌으면(다른 모델이 다시 씀) 처음부터 읽는다. */
    private fun follow(text: String) {
        if (!text.startsWith(full.take(taken))) {
            taken = 0
            started = false
        }
        full = text
    }

    private fun take(end: Int): List<String> {
        val piece = cleanForSpeech(full.substring(taken, end))
        taken = end
        if (piece.none { it.isLetterOrDigit() }) return emptyList()
        started = true
        return splitForSpeech(piece)
    }

    /** 글에서 문장이 끝난 마지막 자리(뒤 공백·줄바꿈 포함). 없으면 0. */
    private fun lastBoundary(text: String): Int {
        val end = BOUNDARY.findAll(text, taken).map { it.range.last + 1 }
            // "1. 첫째"의 번호 뒤에서 끊지 않는다.
            .lastOrNull { !LIST_NUMBER.containsMatchIn(text.substring(taken, it)) } ?: return 0
        // 코드 블록 안에서 끊으면 코드를 소리 내어 읽게 된다.
        val open = FENCE.findAll(text.substring(0, end)).count() % 2 == 1
        return if (open) text.lastIndexOf("```", end - 1).coerceAtLeast(0) else end
    }

    private companion object {
        val BOUNDARY = Regex("[.!?。！？…]+[\"'”’)]*\\s|\\n+")
        val LIST_NUMBER = Regex("(^|\\n)\\s*\\d+[.)]\\s*$")
        val FENCE = Regex("```")
    }
}
