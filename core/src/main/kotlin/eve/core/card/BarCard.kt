package eve.core.card

import eve.core.Action
import eve.core.food.FoodText
import eve.core.food.Martestro
import eve.core.life.LifeBook
import eve.core.life.LifeText
import java.time.LocalDate

/** 줄 앞에 그리는 그림. */
enum class BarMark { GENSHIN, SILVER, SUN, PARTLY, CLOUD, FOG, RAIN, SNOW, EVENT, PERK, SPEND }

/** 카드의 한 줄. [share]는 막대 길이(0~1), 없으면 막대를 안 그린다. [note]는 밑에 작게 적는 말. [mark]가 있으면 막대는 [side]의 "지금/최대"를 채운 게이지다. */
data class BarRow(val text: String, val side: String? = null, val share: Float? = null, val note: String? = null, val mark: BarMark? = null)

/** 늘어난 홈 위젯 안에 보여 줄 내용. [big]은 한눈에 볼 값. */
data class BarCard(val label: String, val big: String? = null, val rows: List<BarRow> = emptyList(), /** 누르면 여는 웹 주소. */ val link: String? = null) {
    /** 읽는 데 걸리는 시간을 재는 글. */
    val text: String get() = (listOfNotNull(label, big) + rows.flatMap { listOfNotNull(it.text, it.side, it.note) }).joinToString(" ")
}

/**
 * 도구를 쓴 뒤 그 결과를 카드로 만든다. 말로만 하면 되는 것이나 모르는 모양이면 null(답은 글로 보인다).
 * 실행 결과 글의 모양이 바뀌면 [BarCardsTest]가 잡는다.
 */
object BarCards {
    private val EVENT = Regex("^\\[[^]]*] (\\S+) (종일|\\d\\d:\\d\\d-\\d\\d:\\d\\d) (.+)$")
    private val ROUTE = Regex("^(.+?)까지 대중교통 (\\d+)분, (환승 없음|환승 \\d+번)(?:\\((.+?)\\))?(?:\\. (.+?))?(?: · 오늘 조회 \\d+번 남음)?$")
    private val LEAVE = Regex("^(.+)까지 가려면 (.+)에 출발")
    private val RESERVED = Regex("^(.+?)까지 (.+), 나갈 때 알려줄게$")
    private val STOPS = Regex("^(.+?)까지 ((?:약 )?\\d+정거장)")
    private val WATCHING = Regex("^감시 시작함: (.+?)\\. (.+)$", RegexOption.DOT_MATCHES_ALL)

    fun of(action: Action, result: String, life: () -> LifeBook?, today: LocalDate): BarCard? = when (action) {
        is Action.CalendarList -> calendar(result)
        is Action.TravelTime -> route(result)
        is Action.DepartureAlert -> RESERVED.find(result)?.destructured?.let { (at, place) -> BarCard("출발 알림", place, listOf(BarRow("도착할 시각", at))) }
        is Action.RideWake, Action.RideLeft -> STOPS.find(result)?.destructured?.let { (place, left) -> BarCard("내릴 곳", left, listOf(BarRow("${place}까지"))) }
        is Action.TicketWatchStart -> WATCHING.find(result)?.destructured?.let { (line, rest) -> BarCard("표 감시 시작", rows = listOf(BarRow(line), BarRow(rest))) }
        Action.TicketWatchList -> result.takeIf { "→" in it }?.let { BarCard("표 감시", rows = it.lines().map(::BarRow)) }
        is Action.CompareReport -> if ("비교를 시작했어요" in result) BarCard("비교 레포트", "조사 시작", listOf(BarRow(action.a), BarRow(action.b))) else null
        is Action.QueryLog -> life()?.let { LifeText.card(it, action.query, today) }
        Action.DailyBrief -> result.lines().takeIf { it.size > 1 }?.let { l -> BarCard("브리핑", rows = BriefRows.of(l)) }
        is Action.SuggestMeal -> result.lines().takeIf { it.first() == FoodText.TITLE }?.let { l -> BarCard("오늘 뭐 먹지", rows = l.drop(1).map { BarRow(it) }, link = Martestro.SITE) }
        Action.GenshinStatus -> result.takeIf { it.startsWith("레진") }?.let { BarCard("원신", rows = BriefRows.of(it.lines())) }
        Action.SilverStatus, is Action.SetSilverEnergy -> result.lines().dropWhile { !it.startsWith("기력") }.ifEmpty { null }?.let { BarCard("실버 팰리스", rows = BriefRows.of(it)) }
        else -> null
    }

    private fun calendar(result: String): BarCard? {
        val rows = result.lines().map { l ->
            EVENT.find(l)?.destructured?.let { (day, time, what) -> BarRow(what, "$day ${time.substringBefore('-')}") }
                ?: if (l.startsWith("외 ")) BarRow(l) else return null
        }
        return BarCard("일정", rows = rows)
    }

    private fun route(result: String): BarCard? {
        val (place, minutes, transfer, lines, by) = ROUTE.find(result)?.destructured ?: return null
        val leave = LEAVE.find(by)
        return BarCard(
            "${place}까지", if (leave != null) "${leave.groupValues[2]} 출발" else "${minutes}분",
            listOfNotNull(
                BarRow("대중교통 ${minutes}분", transfer),
                lines.ifEmpty { null }?.let(::BarRow),
                if (leave != null) BarRow("도착할 시각", leave.groupValues[1]) else by.ifEmpty { null }?.let(::BarRow),
            ),
        )
    }
}
