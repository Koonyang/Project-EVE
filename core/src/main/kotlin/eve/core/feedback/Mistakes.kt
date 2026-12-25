package eve.core.feedback

import eve.core.ChatMessage
import eve.core.EveJson
import eve.core.call.Redactor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable

/** 부른 도구 하나와 그 결과. */
@Serializable
data class MistakeStep(val tool: String, val args: String, val result: String)

/** 틀린 답 하나: 그 차례에 한 말·부른 도구·답. */
@Serializable
data class Mistake(
    val id: String,
    val at: Long,
    val said: String,
    val reply: String,
    val steps: List<MistakeStep> = emptyList(),
    /** 직전 대화 두 번. */
    val before: List<String> = emptyList(),
    val model: String = "",
    /** 예비·센 모델이 답했을 때의 안내. */
    val note: String? = null,
    val version: String = "",
    /** 버튼이 아니라 고치는 말을 듣고 저장했다. */
    val auto: Boolean = false,
    /** 사용자가 고쳐 한 말. */
    val fix: String? = null,
)

/** 최신순. */
@Serializable
data class MistakeBook(val items: List<Mistake> = emptyList())

/** 틀린 답 모음. 평가 문제(EvalCases)로 옮기려고 폰 안에만 모은다. */
object Mistakes {
    const val KEEP = 50
    const val MAX_TEXT = 1_000
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd (E) HH:mm", Locale.KOREAN)

    /** 대화 기록의 마지막 차례를 뽑는다. */
    fun capture(
        history: List<ChatMessage>, at: Long, model: String, note: String?, version: String,
        id: String = UUID.randomUUID().toString(),
    ): Mistake? {
        val start = history.indexOfLast { it.role == "user" }
        if (start < 0) return null
        val turn = history.drop(start)
        val results = turn.filter { it.role == "tool" }.associate { it.toolCallId to it.content.orEmpty() }
        return Mistake(
            id = id, at = at,
            said = cut(turn.first().content.orEmpty()),
            reply = cut(turn.last().takeIf { it.role == "assistant" }?.content.orEmpty()),
            steps = turn.flatMap { it.toolCalls.orEmpty() }
                .map { MistakeStep(it.function.name, cut(it.function.arguments), cut(results[it.id].orEmpty())) },
            before = history.take(start)
                .filter { it.role in setOf("user", "assistant") && !it.content.isNullOrBlank() }
                .takeLast(4).map { (if (it.role == "user") "나: " else "빌레: ") + cut(it.content.orEmpty()) },
            model = model, note = note, version = version,
        )
    }

    /** 버튼: 없으면 담고, 있으면 뺀다. */
    fun toggle(book: MistakeBook, m: Mistake): MistakeBook =
        if (book.items.any { it.id == m.id }) remove(book, m.id) else add(book, m)

    /** 고치는 말을 들었다. 이미 담은 답이면 처음 고친 말만 남긴다. */
    fun addAuto(book: MistakeBook, m: Mistake, fix: String): MistakeBook =
        if (book.items.none { it.id == m.id }) add(book, m.copy(auto = true, fix = cut(fix)))
        else MistakeBook(book.items.map { if (it.id == m.id && it.fix == null) it.copy(fix = cut(fix)) else it })

    fun remove(book: MistakeBook, id: String) = MistakeBook(book.items.filter { it.id != id })

    private fun add(book: MistakeBook, m: Mistake) = MistakeBook((listOf(m) + book.items).take(KEEP))

    /** 복사할 글. 번호·이메일은 가리지만 이름과 문자 내용은 남는다. */
    fun format(items: List<Mistake>, zone: ZoneId = ZoneId.systemDefault()): String =
        items.joinToString("\n\n---\n\n") { m ->
            buildList {
                add(listOfNotNull(
                    TIME.format(Instant.ofEpochMilli(m.at).atZone(zone)), m.model.ifEmpty { "AI 안 씀" },
                    "빌레 ${m.version}", if (m.auto) "자동" else null,
                ).joinToString(" · "))
                m.note?.let { add("($it)") }
                if (m.before.isNotEmpty()) { add("[직전 대화]"); addAll(m.before) }
                add("[틀린 차례]")
                add("나: ${m.said}")
                m.steps.forEach { add("도구: ${it.tool} ${it.args}\n결과: ${it.result}") }
                add("빌레: ${m.reply}")
                m.fix?.let { add("고친 말: $it") }
            }.joinToString("\n") { Redactor.redact(it) }
        }

    fun encode(book: MistakeBook): String = EveJson.encodeToString(MistakeBook.serializer(), book)

    fun decode(json: String?): MistakeBook =
        json?.let { runCatching { EveJson.decodeFromString(MistakeBook.serializer(), it) }.getOrNull() } ?: MistakeBook()

    private fun cut(s: String) = if (s.length <= MAX_TEXT) s else s.take(MAX_TEXT) + "…"
}
