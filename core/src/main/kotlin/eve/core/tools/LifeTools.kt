package eve.core.tools

import eve.core.Action
import eve.core.life.LifeKind
import eve.core.life.LifePeriod
import eve.core.life.LifeQuery
import eve.core.life.LifeUnits
import eve.core.life.SpendCategory
import kotlinx.serialization.json.JsonObject

private const val CATEGORIES = "식비(식사·카페·간식·장보기)|교통|쇼핑|생활(집세·통신·공과금)|의료|문화|기타"

private fun JsonObject.kind() = when (str("kind").lowercase()) {
    "spend" -> LifeKind.SPEND
    "measure" -> LifeKind.MEASURE
    else -> bad("kind는 spend 또는 measure")
}
private fun JsonObject.category() = optStr("category")?.let { SpendCategory.of(it.substringBefore('(')) ?: bad("category는 식비, 교통, 쇼핑, 생활, 의료, 문화, 기타 중 하나") }

/** 말한 그대로 받는다. AI가 숫자로 보내도 읽는다. */
internal fun JsonObject.said(k: String): String? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

internal val lifeTools = listOf<Tool<*>>(
    tool<Action.LogEntry>(
        "log_entry", "사용자가 이미 쓴 돈이나 잰 값(몸무게, 운동, 수면 등)을 생활 기록장에 적는다. 여러 건이면 한 건씩 여러 번 부른다. 아직 안 쓴 돈, 가격 질문, 추천 요청은 적지 않는다",
        text("kind", "spend(지출)|measure(잰 값)"),
        text("name", "무엇인지 짧게. 예: 점심, 택시, 몸무게, 달리기"),
        text("value_text", "말한 금액이나 값을 숫자로 바꾸지 말고 그대로. 예: 9천 원, 만 이천 원, 70, 3킬로, 1시간 반"),
        optText("category", "지출이면 $CATEGORIES 중 하나"),
        optText("date", "YYYY-MM-DD. 오늘이면 생략"),
        flag("refund", "환불받은 돈이면 true"),
        flag("confirmed", "아주 큰 금액을 사용자가 맞다고 확인했을 때만 true"),
        flag("separate", "결제 문자로 이미 적혀 있다는 답을 듣고, 사용자가 따로 적으라고 했을 때만 true"),
        lock = LockRule.OWNER_VOICE,
    ) {
        Action.LogEntry(kind(), str("name"), said("value_text") ?: bad("value_text 누락"), category(),
            optStr("date")?.let { date("date") }, bool("refund"), bool("confirmed"), bool("separate"))
    },
    tool<Action.QueryLog>(
        "query_log", "생활 기록장에서 쓴 돈의 합계나 잰 값의 변화를 찾는다. 합계·평균·비교까지 계산해 준다",
        text("kind", "spend|measure"),
        text("period", "today|yesterday|this_week|last_week|this_month|last_month|this_year|all 또는 YYYY-MM-DD~YYYY-MM-DD"),
        optText("category", "분류를 물었을 때만. 식비|교통|쇼핑|생활|의료|문화|기타"),
        optText("word", "지출 중 특정한 것만 물었을 때 그 낱말. 예: 커피"),
        optText("name", "measure일 때 무엇인지. 예: 몸무게"),
        flag("compare", "이전 기간과 비교하면 true. 예: 지난달보다 늘었어?"),
        flag("list", "내역을 하나씩 물으면 true"),
        lock = LockRule.OWNER_VOICE,
    ) {
        val kind = kind()
        Action.QueryLog(LifeQuery(
            kind, LifePeriod.parse(str("period")) ?: bad("period 형식 오류"),
            name = if (kind == LifeKind.MEASURE) LifeUnits.name(optStr("name") ?: bad("name 누락")) else null,
            category = if (kind == LifeKind.SPEND) category() else null,
            word = if (kind == LifeKind.SPEND) optStr("word") else null,
            compare = bool("compare"), list = bool("list"),
        ))
    },
    tool<Action.EditLog>(
        "edit_log", "생활 기록장에 적은 것을 고치거나 지운다",
        text("target", "방금 적은 것이면 '마지막', 아니면 찾을 말. 예: 택시, 12/27 점심"),
        optText("value_text", "바꿀 금액이나 값을 말한 그대로"),
        optText("name", "바꿀 이름"),
        optText("category", "바꿀 지출 분류"),
        optText("date", "바꿀 날짜 YYYY-MM-DD"),
        flag("delete", "지우려면 true"),
        lock = LockRule.OWNER_VOICE,
    ) {
        val a = Action.EditLog(str("target"), said("value_text"), optStr("name"), category(), optStr("date")?.let { date("date") }, bool("delete"))
        require(a.delete || a.valueText != null || a.name != null || a.category != null || a.date != null) { "무엇을 바꿀지 없음" }
        a
    },
)
