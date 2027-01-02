package eve.core.card

import eve.core.Action
import eve.core.calendar.ref
import eve.core.calendar.CalEvent
import eve.core.calendar.formatEvents
import eve.core.life.LifeBook
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.life.LifePeriod
import eve.core.life.LifeQuery
import eve.core.life.SpendCategory
import eve.core.ticket.BusCheck
import eve.core.ticket.TicketBook
import eve.core.ticket.TicketDesk
import eve.core.ticket.TicketWatch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BarCardsTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.of(2027, 1, 10)
    private val book = LifeBook(listOf(
        spend("1", "2027-01-02", "점심", 9_000.0, SpendCategory.FOOD),
        spend("2", "2027-01-03", "택시", 3_000.0, SpendCategory.TRANSPORT),
        spend("3", "2026-12-30", "책", 50_000.0, SpendCategory.CULTURE),
    ))

    private fun spend(id: String, date: String, name: String, won: Double, c: SpendCategory) =
        LifeEntry(id, date, id.toLong(), LifeKind.SPEND, name, won, "원", c)
    private fun card(a: Action, result: String = "") = BarCards.of(a, result, { book }, today)

    @Test fun eventsBecomeRowsWithoutInnerNumbers() {
        val at = today.atTime(19, 0).atZone(zone).toInstant().toEpochMilli()
        val text = formatEvents(listOf(CalEvent(7, at, at + 3_600_000, "저녁 약속", false, "강남역")), zone)
        assertEquals(BarCard("일정", rows = listOf(BarRow("저녁 약속 @강남역", "1/10(일) 19:00"))), card(Action.CalendarList("", ""), text))
        assertNull(card(Action.CalendarList("", ""), formatEvents(emptyList(), zone)))
        assertNull(card(Action.CalendarList("", ""), "캘린더 권한이 필요해요."))
    }

    @Test fun routeShowsWhenToLeave() {
        val a = Action.TravelTime("서울역", null)
        val by = assertNotNull(card(a, "서울역까지 대중교통 45분, 환승 1번(2호선 → 1호선(급행)). 15:00까지 가려면 14:05에 출발(여유 10분) · 오늘 조회 3번 남음"))
        assertEquals("14:05 출발", by.big)
        assertEquals(listOf("대중교통 45분", "2호선 → 1호선(급행)", "도착할 시각"), by.rows.map { it.text })
        val now = assertNotNull(card(a, "서울역까지 대중교통 45분, 환승 없음"))
        assertEquals("45분", now.big)
        assertEquals(1, now.rows.size)
        assertNull(card(a, "장소를 못 찾았어: 서울역"))
    }

    @Test fun departureAlert() =
        assertEquals(BarCard("출발 알림", "서울역", listOf(BarRow("도착할 시각", "1/11 15:00"))), card(Action.DepartureAlert("서울역", ""), "1/11 15:00까지 서울역, 나갈 때 알려줄게"))

    @Test fun rideShowsStopsLeft() {
        val plan = eve.core.ride.RidePlan("강남역", eve.core.travel.GeoPoint(37.0, 127.0))
        assertEquals(BarCard("내릴 곳", "약 4정거장", listOf(BarRow("강남역까지"))), card(Action.RideLeft, eve.core.ride.RideText.progress(plan, 4, true)))
        assertEquals("12정거장", card(Action.RideWake("강남역"), "강남역까지 12정거장, 30분쯤(수도권2호선). 한 정거장 전에 깨울게")?.big)
        assertNull(card(Action.RideWake("강남역"), "이미 근처야"))
    }

    @Test fun ticketWatches() {
        val w = TicketWatch("a", "서울", "속초", "2027-01-15", "09:00", "12:00", 1)
        val list = assertNotNull(card(Action.TicketWatchList, TicketDesk.list(TicketBook(listOf(w)))))
        assertEquals(listOf("서울→속초 1월 15일 09:00~12:00"), list.rows.map { it.text })
        assertNull(card(Action.TicketWatchList, TicketDesk.list(TicketBook())))
        val reply = TicketDesk.start(w, BusCheck.Seen("서울", "속초", emptyList()), 0, zone).reply
        assertEquals("서울→속초 1월 15일 09:00~12:00", card(Action.TicketWatchStart("", "", "", "", ""), reply)?.rows?.first()?.text)
    }

    @Test fun spendingShowsTotalAndShares() {
        val c = assertNotNull(card(Action.QueryLog(LifeQuery(LifeKind.SPEND, LifePeriod.Named.THIS_MONTH))))
        assertEquals("이번 달 지출", c.label)
        assertEquals("12,000원", c.big)
        assertEquals(listOf(BarRow("식비", "9,000원", 1f), BarRow("교통", "3,000원", 1f / 3)), c.rows)
    }

    @Test fun narrowedSpendingShowsEntries() {
        val c = assertNotNull(card(Action.QueryLog(LifeQuery(LifeKind.SPEND, LifePeriod.Named.THIS_MONTH, category = SpendCategory.FOOD))))
        assertEquals(BarCard("이번 달 식비", "9,000원", listOf(BarRow("점심", "1/2 9,000원"))), c)
        assertNull(card(Action.QueryLog(LifeQuery(LifeKind.SPEND, LifePeriod.Named.TODAY))))
    }

    @Test fun measuresShowTheLatest() {
        val b = LifeBook(listOf(LifeEntry("1", "2027-01-02", 1, LifeKind.MEASURE, "몸무게", 71.0, "kg"), LifeEntry("2", "2027-01-09", 2, LifeKind.MEASURE, "몸무게", 70.5, "kg")))
        val c = assertNotNull(BarCards.of(Action.QueryLog(LifeQuery(LifeKind.MEASURE, LifePeriod.Named.THIS_MONTH, name = "몸무게")), "", { b }, today))
        assertEquals("70.5kg", c.big)
        assertEquals(listOf("1/9", "1/2"), c.rows.map { it.text })
    }

    @Test fun plainWordsStayPlain() = assertNull(card(Action.SetTimer(60, null), "타이머 60초 시작"))

    @Test fun comparingShowsThatItStarted() {
        val a = Action.CompareReport("버즈", "에어팟", emptyList(), true)
        assertEquals(BarCard("비교 레포트", "조사 시작", listOf(BarRow("버즈"), BarRow("에어팟"))), card(a, "버즈, 에어팟 비교를 시작했어요. 찾아보고 알려줄게요."))
        assertNull(card(a, "오류: 검색 키가 없음"))
    }

    @Test fun mealsOpenTheSite() {
        val a = Action.SuggestMeal(eve.core.food.FoodAsk())
        assertEquals(
            BarCard("오늘 뭐 먹지", rows = listOf(BarRow("떡볶이 · 탑마트 떡 할인")), link = "https://koonyang.github.io/martestro/"),
            card(a, "${eve.core.food.FoodText.TITLE}\n떡볶이 · 탑마트 떡 할인"))
        assertNull(card(a, eve.core.food.FoodText.FAILED))
    }

    @Test fun gamesBecomeGauges() {
        assertEquals(
            BarCard("원신", rows = listOf(
                BarRow("원신 레진", "50/200", 0.25f, "내일 1:00에 꽉 참", BarMark.GENSHIN), BarRow("일퀘", "2/4", 0.5f, "추가 보상은 안 받음"), BarRow("변환기 없음"),
            )),
            card(Action.GenshinStatus, "레진 50/200 · 내일 1:00에 꽉 참\n일퀘 2/4 함, 추가 보상은 안 받음\n변환기 없음"))
        assertEquals(listOf(BarRow("실버 팰리스 기력", "300/240", 1f, "꽉 참", BarMark.SILVER)), card(Action.SetSilverEnergy(300), "실버 팰리스 기력을 고침\n기력 300/240 · 꽉 참")?.rows)
        assertNull(card(Action.SilverStatus, eve.core.game.SilverText.NONE))
        assertNull(card(Action.GenshinStatus, eve.core.game.GenshinText.OFF))
    }

    /** 브리핑이 실제로 쓰는 글에서 만든다. 글 모양이 바뀌면 여기서 걸린다. */
    @Test fun briefIsDrawnNotListed() {
        val zone = java.time.ZoneId.of("Asia/Seoul")
        val day = LocalDate.of(2027, 1, 2)
        fun ms(h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        fun event(id: Long, h: Int, title: String) = eve.core.calendar.CalEvent(id, ms(h), ms(h + 1), title, false)
        fun perk(name: String, d: Int) = eve.core.perk.Perk(name, eve.core.perk.PerkKind.COUPON, name, "할인", until = day.plusDays(d.toLong()).toString())
        val dentist = event(1, 15, "치과")
        fun rows(sky: String) = eve.core.brief.BriefText.write(eve.core.brief.BriefData(
            eve.core.brief.Weather(-6, 3, sky, "비" in sky), listOf(dentist, event(2, 19, "지수랑 저녁")),
            mapOf(dentist.ref to ms(14, 20)),
            eve.core.perk.PerkBook(listOf(perk("CU 쿠폰", 0), perk("무비 데이", 2))),
            games = listOf(assertNotNull(eve.core.game.SilverText.brief(eve.core.game.SilverState(94, ms(11, 31)), ms(12, 56), zone))),
        ), day.atTime(12, 56), zone)!!.let { b -> assertNotNull(card(Action.DailyBrief, (listOf(b.title) + b.lines).joinToString("\n"))).rows }
        assertEquals(listOf(
            BarRow("실버 팰리스 기력", "108/240", 108 / 240f, "내일 2:07에 꽉 참 · 11:31에 본 값 기준", BarMark.SILVER),
            BarRow("-6~3°", "1월 2일 토요일", note = "맑음", mark = BarMark.SUN),
            BarRow("치과", "15:00", note = "14:20 출발", mark = BarMark.EVENT), BarRow("지수랑 저녁", "19:00"),
            BarRow("CU 쿠폰", "오늘까지", mark = BarMark.PERK), BarRow("무비 데이", "1월 4일까지"),
        ), rows("맑음"))
        listOf("오후에 비" to BarMark.RAIN, "지금 눈" to BarMark.SNOW, "흐림" to BarMark.CLOUD, "안개" to BarMark.FOG, "구름 조금" to BarMark.PARTLY)
            .forEach { (sky, mark) -> assertEquals(mark, rows(sky)[1].mark, sky) }
        assertEquals(listOf(BarRow("1월 2일 토요일"), BarRow("어제", "23,000원", mark = BarMark.SPEND), BarRow("이번 달", "28,000원")),
            card(Action.DailyBrief, "1월 2일 토요일\n지출  어제 23,000원 · 이번 달 28,000원")?.rows)
    }
}
