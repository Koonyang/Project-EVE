package eve.core.tools

import eve.core.Action
import eve.core.calendar.CalScope
import eve.core.calendar.parseRef
import eve.core.calendar.repeatRule
import kotlinx.serialization.json.JsonObject

private val refParam = text("ref", "calendar_list 결과의 [ ] 안 값")
private val scopeParam = optText("scope", "반복 일정일 때 this(이번만)|all(전체)")

private fun JsonObject.ref(): String =
    str("ref").also { require(parseRef(it) != null) { "ref 형식 오류. calendar_list로 먼저 찾을 것" } }

private fun JsonObject.scope(): CalScope? = when (optStr("scope")?.lowercase()) {
    null -> null
    "this" -> CalScope.THIS
    "all" -> CalScope.ALL
    else -> bad("scope는 this|all")
}

internal val calendarTools = listOf<Tool<*>>(
    tool<Action.CalendarList>(
        "calendar_list", "기간 안 일정을 본다. 수정·삭제 전에 반드시 이걸로 ref를 얻는다",
        text("from", "시작 날짜 YYYY-MM-DD"),
        text("to", "끝 날짜 YYYY-MM-DD(포함)"),
        lock = LockRule.OWNER_VOICE,
    ) { Action.CalendarList(date("from"), date("to")) },
    tool<Action.CalendarAdd>(
        "calendar_add", "기본 캘린더에 일정을 바로 추가한다",
        text("title", "일정 제목"),
        text("start", "$WHEN_DESC. 연도를 말하지 않았으면 매년 반복(생일 등)이라도 오늘 이후 가장 가까운 날의 연도"),
        optText("end", "$WHEN_DESC. 종일이면 마지막 날짜(포함). 없으면 1시간(종일은 하루)"),
        optText("place", "장소"),
        optText("repeat", "none|daily|weekly|monthly|yearly"),
        lock = LockRule.OWNER_VOICE,
    ) {
        Action.CalendarAdd(
            str("title"), whenStr("start"), optWhen("end"), optStr("place"),
            optStr("repeat")?.also { repeatRule(it) }, // 틀린 값이면 여기서 던진다
        )
    },
    tool<Action.CalendarUpdate>(
        "calendar_update", "일정을 고친다. 바꿀 항목만 넣는다. 해당 일정이 여럿이면 짐작하지 말고 사용자에게 먼저 물어본다",
        refParam,
        optText("title", "새 제목"),
        optText("start", WHEN_DESC),
        optText("end", "$WHEN_DESC. 종일이면 마지막 날짜(포함)"),
        optText("place", "새 장소"),
        scopeParam,
        lock = LockRule.OWNER_VOICE,
    ) { Action.CalendarUpdate(ref(), optStr("title"), optWhen("start"), optWhen("end"), optStr("place"), scope()) },
    tool<Action.CalendarDelete>(
        "calendar_delete", "일정을 지운다. 해당 일정이 여럿이면 짐작하지 말고 사용자에게 먼저 물어본다",
        refParam,
        scopeParam,
        lock = LockRule.OWNER_VOICE,
    ) { Action.CalendarDelete(ref(), scope()) },
)
