package eve.core.tools

import eve.core.Action
import eve.core.routine.RoutineTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

internal val operateScreen = tool<Action.OperateScreen>(
    "operate_screen", "앱 화면을 보면서 눌러서 일을 처리한다(출석체크, 이어보기 등). 루틴이 있으면 run_routine 우선",
    text("goal", "화면에서 할 일"),
    optText("app", "시작할 앱 이름(없으면 지금 화면에서 시작)"),
    lock = LockRule.APP, usage = { a, e -> e.copy(app = a.app) },
    confirm = { a, _ -> "화면 조작" to (a.app?.let { "$it: " }.orEmpty() + a.goal) },
) { Action.OperateScreen(str("goal"), optStr("app")) }

internal val lookAtScreen = tool<Action.LookAtScreen>(
    "look_at_screen", "지금 사용자가 보고 있는 화면의 글자를 읽는다. '이거 봐줘', '화면에 뭐야'처럼 화면을 가리킬 때만",
    optText("question", "화면에서 알고 싶은 것(선택)"),
    lock = LockRule.UNLOCK,
) { Action.LookAtScreen(optStr("question")) }

internal val runRoutine = tool<Action.RunRoutine>(
    "run_routine", "등록된 루틴을 실행한다. 시스템 프롬프트의 루틴 목록에 있는 이름만",
    text("name", "루틴 이름"),
    lock = LockRule.APP, usage = { a, e -> e.copy(routine = a.name) },
    confirm = { a, _ -> "루틴 실행" to a.name },
) { Action.RunRoutine(str("name")) }

internal val scheduleRoutine = tool<Action.ScheduleRoutine>(
    "schedule_routine", "등록된 루틴을 정한 시각마다 할지 물어보게 하거나 끈다. '매일 밤 11시에 출석체크 해 줘', '출석체크 이제 묻지 마'. 지금 바로 하라는 말이면 run_routine",
    text("name", "루틴 이름"),
    optNumber("hour", "시(0-23). off가 아니면 필수. 몇 시인지 모르면 먼저 물어본다"),
    optNumber("minute", "분(0-59)"),
    optNumbers("days", "반복 요일. 1=일,2=월,…,7=토. 매일이면 생략"),
    flag("off", "true면 정한 시각을 없앤다"),
    lock = LockRule.OWNER_VOICE, usage = { a, e -> e.copy(routine = a.name) },
) {
    Action.ScheduleRoutine(str("name"), if (bool("off")) null else RoutineTime(
        int("hour").also { require(it in 0..23) { "hour 범위 오류" } },
        (optInt("minute") ?: 0).also { require(it in 0..59) { "minute 범위 오류" } },
        (this["days"] as? JsonArray).orEmpty().map { d -> d.jsonPrimitive.int.also { require(it in 1..7) { "days 범위 오류" } } }.distinct().sorted(),
    ))
}
