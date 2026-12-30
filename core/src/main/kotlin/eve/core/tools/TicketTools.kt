package eve.core.tools

import eve.core.Action
import java.time.LocalTime

private fun hhmm(s: String, k: String): String =
    runCatching { LocalTime.parse(s.padStart(5, '0')).toString().take(5) }.getOrNull() ?: bad("$k 형식 오류(HH:mm)")

internal val ticketTools = listOf<Tool<*>>(
    tool<Action.TicketWatchStart>(
        "ticket_watch", "시외버스 빈자리를 뒤에서 계속 확인하다가 자리가 나면 알람을 울린다. 예매는 하지 않는다. KTX·SRT·고속버스는 아직 안 된다",
        text("from", "출발 터미널. 말한 그대로"),
        text("to", "도착 터미널. 말한 그대로"),
        text("date", "타는 날 YYYY-MM-DD"),
        text("start", "출발 시간대의 시작 HH:mm"),
        text("end", "출발 시간대의 끝 HH:mm"),
        optNumber("seats", "필요한 자리 수(기본 1)"),
        lock = LockRule.APP,
        confirm = { a, _ -> "표 감시" to "${a.from}→${a.to} ${a.date} ${a.start}~${a.end}" },
    ) {
        Action.TicketWatchStart(str("from"), str("to"), date("date"), hhmm(str("start"), "start"), hhmm(str("end"), "end"),
            (optInt("seats") ?: 1).also { require(it in 1..10) { "seats는 1~10" } })
    },
    tool<Action.TicketWatchList>(
        "ticket_list", "보고 있는 표 감시를 알려 준다",
        lock = LockRule.APP,
        confirm = { _, _ -> "표 감시 보기" to "" },
    ) { Action.TicketWatchList },
    tool<Action.TicketWatchStop>(
        "ticket_stop", "표 감시를 끈다",
        text("target", "끌 감시의 출발지나 도착지. 모두 끄려면 '전부'"),
        lock = LockRule.APP,
        confirm = { a, _ -> "표 감시 끄기" to a.target },
    ) { Action.TicketWatchStop(str("target")) },
)
