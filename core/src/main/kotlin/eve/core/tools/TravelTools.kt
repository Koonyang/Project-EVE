package eve.core.tools

import eve.core.Action

private const val PLACE_DESC = "장소 이름. 지점까지 구체적으로(예: 스타벅스 강남역점)"

internal val travelTools = listOf<Tool<*>>(
    tool<Action.TravelTime>(
        "travel_time", "현재 위치에서 대중교통으로 얼마나 걸리는지, 언제 나가야 하는지 알아본다",
        text("to", PLACE_DESC),
        optText("arrive_by", "도착해야 하는 시각 YYYY-MM-DDTHH:mm(선택)"),
        lock = LockRule.APP,
        confirm = { a, _ -> "길찾기" to a.to },
    ) { Action.TravelTime(str("to"), optClock("arrive_by")) },
    tool<Action.NearbyPlace>(
        "nearby_place", "현재 위치에서 가까운 곳과 거리, 걸어서 걸리는 시간을 찾는다(버스정류장, 지하철역, 편의점, 약국 등). 현재 위치는 이 도구가 알아낸다",
        text("query", "찾을 곳의 종류나 이름만. 예: 버스정류장, 약국, 스타벅스"),
        lock = LockRule.APP,
        confirm = { a, _ -> "주변 찾기" to a.query },
    ) { Action.NearbyPlace(str("query")) },
    tool<Action.DepartureAlert>(
        "departure_alert", "도착 시각에 맞춰 나갈 때가 되면 알려 주도록 예약한다. 캘린더에 장소가 있는 일정은 자동으로 알리니 따로 예약하지 않는다. 시각을 바꿀 때는 옛 예약을 departure_cancel로 끄고 새로 예약한다",
        text("to", PLACE_DESC),
        text("arrive_by", "도착해야 하는 시각 YYYY-MM-DDTHH:mm"),
        lock = LockRule.APP,
        confirm = { a, _ -> "출발 알림" to "${a.to} · ${a.arriveBy.replace('T', ' ')}까지" },
    ) { Action.DepartureAlert(str("to"), clock("arrive_by")) },
    tool<Action.DepartureCancel>(
        "departure_cancel", "출발 알림을 끈다",
        text("to", "끌 출발 알림의 장소나 일정 제목"),
        optText("arrive_by", "같은 장소가 여럿일 때 도착 시각 YYYY-MM-DDTHH:mm(선택)"),
        lock = LockRule.APP,
        confirm = { a, _ -> "출발 알림 끄기" to a.to },
    ) { Action.DepartureCancel(str("to"), optClock("arrive_by")) },
)
