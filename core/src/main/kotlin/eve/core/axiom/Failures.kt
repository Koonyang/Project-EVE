package eve.core.axiom

import eve.core.EveJson
import eve.core.routine.Routine
import eve.core.screen.ScreenOutcome
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
enum class FailureKind { ROUTINE, SCREEN }

/**
 * 루틴 재생·AI 화면 조작 실패 기록. 대화 원문·연락처·문자 내용은 남기지 않는다.
 * routine은 루틴 이름, label은 못 찾은 버튼 글자, pkg/app은 화면 조작한 앱.
 */
@Serializable
data class FailureEvent(
    val at: Long,
    val kind: FailureKind,
    val routine: String? = null,
    val step: Int? = null,
    val label: String? = null,
    val pkg: String? = null,
    val app: String? = null,
    val reason: String,
)

object Failures {
    const val MAX = 200
    private const val DAY = 24L * 3600 * 1000
    private const val KEEP_DAYS = 30
    private const val WINDOW_DAYS = 14
    private const val ROUTINE_REPEATS = 2
    private const val SCREEN_REPEATS = 3

    /** 기록할 만한 화면 조작 실패면 사유 코드. 성공·사용자 중지·한도·모델 한계는 null. */
    fun screenReason(o: ScreenOutcome?): String? = when (o) {
        ScreenOutcome.STUCK -> "stuck"
        ScreenOutcome.MAX_STEPS -> "max_steps"
        ScreenOutcome.AI_FAILED -> "ai_failed"
        ScreenOutcome.NO_SCREENSHOT -> "no_screenshot"
        ScreenOutcome.UNREADABLE -> "unreadable"
        else -> null
    }

    fun add(list: List<FailureEvent>, e: FailureEvent, now: Long): List<FailureEvent> =
        (list.filter { now - it.at <= KEEP_DAYS * DAY } + e).takeLast(MAX)

    fun clearRoutine(list: List<FailureEvent>, name: String) = list.filterNot { it.kind == FailureKind.ROUTINE && it.routine == name }
    fun clearApp(list: List<FailureEvent>, pkg: String) = list.filterNot { it.kind == FailureKind.SCREEN && it.pkg == pkg }

    /** 최근 14일에 같은 루틴이 2번 이상, 같은 앱 화면 조작이 3번 이상 실패하면 고칠 방법을 제안한다. */
    fun suggest(list: List<FailureEvent>, routines: List<Routine>, now: Long): List<Suggestion> {
        val recent = list.filter { now - it.at <= WINDOW_DAYS * DAY }
        val fixes = recent.filter { it.kind == FailureKind.ROUTINE }.groupBy { it.routine }.mapNotNull { (name, es) ->
            val r = routines.firstOrNull { it.name == name } ?: return@mapNotNull null
            if (es.size < ROUTINE_REPEATS) return@mapNotNull null
            val top = es.groupingBy { it.step to it.label }.eachCount().maxBy { it.value }.key
            val where = listOfNotNull(top.first?.let { "${it}단계" }, top.second?.let { "'$it'" }).joinToString(" ")
            Suggestion(UUID.randomUUID().toString(), "'${r.name}' 루틴이 자주 막혀요",
                "최근 ${es.size}번 ${where}에서 멈췄어요. 앱 화면이 바뀐 것 같아요. 다시 녹화할까요?",
                SuggestionBody.FixRoutine(r.id), now)
        }
        val records = recent.filter { it.kind == FailureKind.SCREEN && it.pkg != null }.groupBy { it.pkg!! }.mapNotNull { (pkg, es) ->
            if (es.size < SCREEN_REPEATS) return@mapNotNull null
            val app = es.last().app ?: pkg
            Suggestion(UUID.randomUUID().toString(), "'$app' 루틴 만들까요?",
                "AI 화면 조작이 최근 ${es.size}번 실패했어요. 한 번 직접 녹화해 두면 확실해요.",
                SuggestionBody.NewRoutine(app, emptyList(), pkg), now)
        }
        return fixes + records
    }

    private val serializer = ListSerializer(FailureEvent.serializer())
    fun encode(list: List<FailureEvent>): String = EveJson.encodeToString(serializer, list)
    fun decode(json: String): List<FailureEvent> = runCatching { EveJson.decodeFromString(serializer, json) }.getOrDefault(emptyList())
}
