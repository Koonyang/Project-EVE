package eve.core.memory

import eve.core.ChatMessage
import eve.core.life.LifeText
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 사용자가 빌레의 실수를 고치는 말을 잡아 CORRECTIONS 기억으로 남긴다. */
object Corrections {
    private val leadNo = Regex("^아니(야|라|고)?[\\s,.!]+(?!(근데|그런데|그럼|그래서|있잖아|진짜|대박))\\S")
    private val phrases = listOf("그게 아니", "그거 아니", "틀렸", "틀린", "잘못 알아", "잘못 들", "잘못했", "라니까", "했잖아")
    /** "그거 말고 다른 거"처럼 직전 답을 가리키는 말. "치킨 말고 피자 먹을래"는 그냥 하고 싶은 말이다. */
    private val notThat = Regex("(^|\\s)[그이저](거|것|게|건|걸)?\\s?말고")
    /** "7시 말고 8시"의 "7시". */
    private val instead = Regex("(\\S+)\\s?말고")

    fun isCorrection(text: String): Boolean {
        val t = text.trim()
        return leadNo.containsMatchIn(t) || notThat.containsMatchIn(t) || phrases.any { it in t }
    }

    /** 직전 답에 나온 것을 다른 것으로 바꾸라는 말인지. 빌레가 물어본 것에 고른 것이면 실수를 고친 게 아니다. */
    private fun replaces(prev: String, text: String): Boolean =
        !prev.trimEnd().endsWith("?") && instead.findAll(text).any { it.groupValues[1].length >= 2 && it.groupValues[1] in prev }

    /** 직전 빌레 답이 있고 교정 말이면 저장할 문장, 아니면 null. */
    fun noteFor(history: List<ChatMessage>, userText: String): String? {
        val prev = history.lastOrNull { it.role == "assistant" && !it.content.isNullOrBlank() }?.content ?: return null
        if (!isCorrection(userText) && !replaces(prev, userText)) return null
        // "따로 적을까요?"에 "아니 같은 거야"는 물음에 답한 것이지 실수를 고친 게 아니다.
        if (LifeText.ALREADY_PAID in prev) return null
        val p = prev.replace('\n', ' ').trim().take(70)
        val u = userText.replace('\n', ' ').trim().take(100)
        return "빌레가 '$p'라고 했다가 사용자가 고침: $u".take(Memories.MAX_LEN)
    }

    /** 이번 턴 기록에 remember(topic=corrections) 호출이 있었는지. */
    fun savedIn(turn: List<ChatMessage>): Boolean = turn.flatMap { it.toolCalls.orEmpty() }.any { c ->
        c.function.name == "remember" && runCatching {
            Json.parseToJsonElement(c.function.arguments).jsonObject["topic"]?.jsonPrimitive?.content
        }.getOrNull().equals("corrections", ignoreCase = true)
    }

    fun save(
        book: MemoryBook,
        history: List<ChatMessage>,
        userText: String,
        now: Long,
        id: () -> String = { UUID.randomUUID().toString() },
    ): MemoryBook = noteFor(history, userText)?.let { Memories.add(book, it, MemoryTopic.CORRECTIONS, now, id = id) } ?: book
}
