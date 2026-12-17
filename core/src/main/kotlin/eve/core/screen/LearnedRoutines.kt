package eve.core.screen

import eve.core.axiom.Suggestion
import eve.core.axiom.SuggestionBody
import eve.core.routine.MatchLevel
import eve.core.routine.Routine
import eve.core.routine.RoutineStep
import eve.core.routine.matchRoutine
import eve.core.routine.stepFor
import java.util.UUID

/** AI 화면 조작이 성공한 경로를 루틴으로 바꾼다. 다음부터는 AI 없이 재생. */
object LearnedRoutines {
    private val politeTail = Regex("\\s*(좀\\s*)?(해\\s*줘|해\\s*주세요|줘|주세요|해라|해|하렴|렴)\\s*[.!?~]*$")

    /** 루틴으로 재생할 수 없는 동작(뒤로, 글자 입력)이 있거나 누른 게 없으면 null. wait는 건너뛴다. */
    fun steps(trace: List<TracedAction>): List<RoutineStep>? {
        val out = trace.mapNotNull { t ->
            when (val a = t.action) {
                is ScreenAction.Tap -> {
                    val item = t.item ?: return null
                    (stepFor(t.root, item.node) ?: RoutineStep(level = MatchLevel.POINT)).copy(x = item.cx, y = item.cy)
                }
                is ScreenAction.TapXY -> RoutineStep(text = a.label, level = MatchLevel.POINT, x = a.x, y = a.y)
                // 손가락이 위로 가면 화면은 아래로 내려간다.
                is ScreenAction.Scroll -> if (a.up) RoutineStep(level = MatchLevel.SWIPE, x = 500, y = 300, x2 = 500, y2 = 700, ms = 300)
                else RoutineStep(level = MatchLevel.SWIPE, x = 500, y = 700, x2 = 500, y2 = 300, ms = 300)
                is ScreenAction.Wait -> null
                else -> return null
            }
        }
        return out.takeIf { s -> s.any { it.level != MatchLevel.SWIPE } }
    }

    /** 저장 제안. 이미 이 말에 걸리는 루틴이 있으면 null. */
    fun suggest(
        utterance: String,
        goal: String,
        packageName: String,
        steps: List<RoutineStep>,
        existing: List<Routine>,
        now: Long,
    ): Suggestion? {
        if (steps.isEmpty() || matchRoutine(utterance, existing) != null) return null
        val trigger = utterance.replace(politeTail, "").trim().take(30)
        val name = goal.trim().take(30).ifEmpty { trigger }
        if (name.isEmpty()) return null
        return Suggestion(
            UUID.randomUUID().toString(), "'$name' 루틴으로 저장할까요?",
            "AI가 ${steps.size}단계로 해냈어요. 저장하면 다음엔 AI 없이 바로 해요.",
            SuggestionBody.LearnedRoutine(name, listOfNotNull(trigger.takeIf { it.isNotEmpty() }), packageName, steps), now,
        )
    }

    /** 루틴이 failedIndex 단계에서 막혔는데 AI가 이어서 끝냈으면, 앞 단계 + AI 경로로 루틴을 고치자고 제안한다. */
    fun repair(routine: Routine, failedIndex: Int, fix: List<RoutineStep>, now: Long): Suggestion? {
        if (fix.isEmpty()) return null
        val steps = routine.steps.take(failedIndex) + fix
        return Suggestion(
            UUID.randomUUID().toString(), "'${routine.name}' 루틴을 고칠까요?",
            "${failedIndex + 1}단계가 안 보여서 AI가 대신 끝냈어요. 그 경로로 루틴을 바꾸면 다음엔 안 막혀요.",
            SuggestionBody.LearnedRoutine(routine.name, routine.triggers, routine.packageName, steps, replaceId = routine.id), now,
        )
    }
}
