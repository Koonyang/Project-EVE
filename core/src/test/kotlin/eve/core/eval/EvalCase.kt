package eve.core.eval

import eve.core.Action
import eve.core.ToolCatalog
import java.time.ZonedDateTime

/** 모든 문제가 같은 시각(금요일 오후 2시)에서 시작한다. "내일", "다음 주 월요일"의 정답이 정해지게. */
val EVAL_NOW: ZonedDateTime = ZonedDateTime.parse("2026-12-25T14:00+09:00[Asia/Seoul]")

/** 기대하는 동작 하나. 같은 도구를 여러 번 불러도 그중 하나가 맞으면 된다. */
class Want(val type: Class<out Action>, val note: String, val ok: (Action) -> Boolean) {
    override fun toString() = type.simpleName + if (note.isEmpty()) "" else "($note)"
}

/** 문제 하나. turns는 앞에서부터 차례로 말하고, 채점은 전체 동작과 마지막 답으로 한다. */
class EvalCase(
    val id: String,
    val turns: List<String>,
    val wants: List<Want>,
    val allowed: Set<Class<out Action>>,
    val replyOk: ((String) -> Boolean)?,
    val replyNote: String,
) {
    /** 문제 이름의 첫 부분(알람, 연락 …)이 묶음이다. */
    val group: String get() = id.substringBefore('/')
}

class CaseBuilder(private val id: String, private val turns: List<String>) {
    @PublishedApi internal val wants = mutableListOf<Want>()
    @PublishedApi internal val allowed = mutableSetOf<Class<out Action>>()
    private var replyOk: ((String) -> Boolean)? = null
    private var replyNote = ""

    /** 이 동작이 있어야 한다. note는 틀렸을 때 보고서에 보일 조건. */
    inline fun <reified A : Action> want(note: String = "", noinline ok: (A) -> Boolean = { true }) {
        wants += Want(A::class.java, note) { it is A && ok(it) }
        allowed += A::class.java
    }

    /** 있어도 되고 없어도 되는 동작. 여기에도 want에도 없는 동작을 하면 틀린 것으로 친다. */
    inline fun <reified A : Action> allow() { allowed += A::class.java }

    fun reply(note: String, ok: (String) -> Boolean) { replyNote = note; replyOk = ok }

    fun build() = EvalCase(id, turns, wants, allowed, replyOk, replyNote)
}

/** 채점. 틀린 이유 목록을 돌려준다. 비어 있으면 정답. */
fun grade(case: EvalCase, actions: List<Action>, reply: String): List<String> = buildList {
    case.wants.filter { w -> actions.none(w.ok) }.forEach { add("안 함: $it") }
    actions.filter { it.javaClass !in case.allowed }.forEach { add("엉뚱한 동작: $it") }
    // 문자·전화·일정처럼 되돌리기 힘든 건 도구가 맞아도 내용이 틀리면 안 된다.
    actions.filter { it.javaClass in case.allowed && ToolCatalog.of(it).name in IRREVERSIBLE }
        .filter { a -> case.wants.any { it.type == a.javaClass } && case.wants.none { it.ok(a) } }
        .forEach { add("내용이 틀림: $it") }
    if (case.replyOk?.invoke(reply) == false) add("답이 기준에 안 맞음(${case.replyNote})")
}

private val IRREVERSIBLE = setOf("send_sms", "call", "calendar_add", "calendar_update", "calendar_delete")

/** 같은 시각인지. AI는 18:00을 18:00:00으로도 쓰고, 앱은 둘 다 알아듣는다. */
fun String?.sameTime(expected: String): Boolean = this?.replace(Regex("(T\\d{2}:\\d{2}):00$"), "$1") == expected
