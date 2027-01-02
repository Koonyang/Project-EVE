package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ToolsTest {
    @Test fun parsesInterpret() {
        assertEquals(Action.Interpret("일본어"), ToolParser.parse("interpret", """{"language":"일본어"}""").getOrThrow())
        assertEquals(Action.Interpret(null), ToolParser.parse("interpret", "{}").getOrThrow())
    }

    @Test fun parsesSetAlarm() =
        assertEquals(Action.SetAlarm(7, 30, "기상", null),
            ToolParser.parse("set_alarm", """{"hour":7,"minute":30,"label":"기상"}""").getOrThrow())

    @Test fun parsesAlarmDays() =
        assertEquals(Action.SetAlarm(6, 0, null, listOf(2, 3)),
            ToolParser.parse("set_alarm", """{"hour":6,"minute":0,"days":[2,3]}""").getOrThrow())

    @Test fun rejectsOutOfRangeAlarm() =
        assertTrue(ToolParser.parse("set_alarm", """{"hour":24,"minute":0}""").isFailure)

    @Test fun rejectsNonPositiveTimer() =
        assertTrue(ToolParser.parse("set_timer", """{"seconds":0}""").isFailure)

    @Test fun parsesSendSms() =
        assertEquals(Action.SendSms("01012345678", "늦어"),
            ToolParser.parse("send_sms", """{"to":"01012345678","body":"늦어"}""").getOrThrow())

    @Test fun parsesSearchInApp() =
        assertEquals(Action.SearchInApp("유튜브", "밤수록"),
            ToolParser.parse("search_in_app", """{"app":"유튜브","query":"밤수록"}""").getOrThrow())

    @Test fun rejectsNonUrl() =
        assertTrue(ToolParser.parse("open_url", """{"url":"그냥 글자"}""").isFailure)

    @Test fun failsOnMalformedJson() =
        assertTrue(ToolParser.parse("call", "{to:").isFailure)

    @Test fun failsOnMissingField() =
        assertTrue(ToolParser.parse("call", "{}").isFailure)

    @Test fun failsOnUnknownTool() {
        val r = ToolParser.parse("delete_all", "{}")
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("알 수 없는 도구"))
    }

    @Test fun catalogHasAllTools() = assertEquals(
        setOf("save_perk", "find_perk", "remove_perk", "show_barcode", "save_barcode", "compare_barcode", "log_entry", "query_log", "edit_log", "set_alarm", "set_timer", "find_contact", "send_sms", "call", "open_app", "search_in_app", "open_url", "run_routine", "schedule_routine", "operate_screen", "remember", "forget", "calculate", "recall_memory", "look_at_screen", "device_control", "calendar_list", "calendar_add", "calendar_update", "calendar_delete", "web_search", "read_page", "travel_time", "nearby_place", "departure_alert", "departure_cancel", "ticket_watch", "ticket_list", "ticket_stop", "interpret", "compare_report", "daily_brief", "last_watched", "compass", "counter", "open_gauge", "ride_wake", "ride_stop", "ride_left", "suggest_meal", "genshin_status", "silver_energy", "set_silver_energy"),
        ToolCatalog.specs.map { it.function.name }.toSet())

    @Test fun parsesMealWishes() = assertEquals(
        Action.SuggestMeal(eve.core.food.FoodAsk(listOf("돼지고기", "햄"), emptyList(), cheap = true)),
        ToolParser.parse("suggest_meal", """{"avoid":"돼지고기, 햄,","cheap":true}""").getOrThrow())

    @Test fun parsesCalendarAdd() =
        assertEquals(Action.CalendarAdd("치과", "2026-12-28T10:00", null, null, null),
            ToolParser.parse("calendar_add", """{"title":"치과","start":"2026-12-28T10:00"}""").getOrThrow())

    @Test fun calendarAddRejectsBadStart() =
        assertTrue(ToolParser.parse("calendar_add", """{"title":"치과","start":"내일"}""").isFailure)

    @Test fun calendarAddRejectsBadRepeat() =
        assertTrue(ToolParser.parse("calendar_add", """{"title":"x","start":"2026-12-28","repeat":"hourly"}""").isFailure)

    @Test fun parsesCalendarDeleteScope() =
        assertEquals(Action.CalendarDelete("1@2", eve.core.calendar.CalScope.THIS),
            ToolParser.parse("calendar_delete", """{"ref":"1@2","scope":"this"}""").getOrThrow())

    @Test fun calendarUpdateRejectsBadRef() =
        assertTrue(ToolParser.parse("calendar_update", """{"ref":"회의","start":"2026-12-28T10:00"}""").isFailure)

    @Test fun parsesCalendarList() =
        assertEquals(Action.CalendarList("2026-12-22", "2026-12-28"),
            ToolParser.parse("calendar_list", """{"from":"2026-12-22","to":"2026-12-28"}""").getOrThrow())

    @Test fun parsesWebSearchDefaultKind() =
        assertEquals(Action.WebSearch("날씨", eve.core.web.SearchKind.WEB), ToolParser.parse("web_search", """{"query":"날씨"}""").getOrThrow())

    @Test fun parsesWebSearchNews() =
        assertEquals(Action.WebSearch("x", eve.core.web.SearchKind.NEWS), ToolParser.parse("web_search", """{"query":"x","kind":"news"}""").getOrThrow())

    @Test fun webSearchRejectsUnknownKind() =
        assertTrue(ToolParser.parse("web_search", """{"query":"x","kind":"image"}""").isFailure)

    @Test fun parsesReadPage() =
        assertEquals(Action.ReadPage("https://a.com/x"), ToolParser.parse("read_page", """{"url":"https://a.com/x"}""").getOrThrow())

    @Test fun readPageRejectsNonUrl() = assertTrue(ToolParser.parse("read_page", """{"url":"그 페이지"}""").isFailure)

    @Test fun parsesGaugeTools() {
        fun p(name: String, json: String) = ToolParser.parse(name, json)
        assertEquals(Action.FindDirection(eve.core.gauge.Direction.N), p("compass", "{}").getOrThrow())
        assertEquals(Action.FindDirection(eve.core.gauge.Direction.SW), p("compass", """{"to":"남서"}""").getOrThrow())
        assertEquals(Action.Count(eve.core.gauge.CountOp.ADD, -2), p("counter", """{"op":"add","amount":-2}""").getOrThrow())
        assertTrue(p("counter", """{"op":"set"}""").isFailure)
        assertTrue(p("compass", """{"to":"위"}""").isFailure)
        assertTrue(p("open_gauge", """{"kind":"저울"}""").isFailure)
    }

    @Test fun parsesDepartureTools() {
        assertEquals(Action.RideWake("강남역"), ToolParser.parse("ride_wake", """{"to":"강남역"}""").getOrThrow())
        assertEquals(Action.RideStop, ToolParser.parse("ride_stop", "{}").getOrThrow())
        assertEquals(Action.NearbyPlace("버스정류장"), ToolParser.parse("nearby_place", """{"query":"버스정류장"}""").getOrThrow())
        assertEquals(Action.TravelTime("강남역", null), ToolParser.parse("travel_time", """{"to":"강남역"}""").getOrThrow())
        assertEquals(Action.TravelTime("강남역", "2026-12-23T15:00"),
            ToolParser.parse("travel_time", """{"to":"강남역","arrive_by":"2026-12-23T15:00"}""").getOrThrow())
        assertEquals(Action.DepartureAlert("강남역", "2026-12-23T15:00"),
            ToolParser.parse("departure_alert", """{"to":"강남역","arrive_by":"2026-12-23T15:00"}""").getOrThrow())
        assertEquals(Action.DepartureCancel("강남역", "2026-12-23T15:00"),
            ToolParser.parse("departure_cancel", """{"to":"강남역","arrive_by":"2026-12-23T15:00"}""").getOrThrow())
        assertEquals(Action.DepartureCancel("강남역"), ToolParser.parse("departure_cancel", """{"to":"강남역"}""").getOrThrow())
    }

    @Test fun departureNeedsAClockTime() {
        assertTrue(ToolParser.parse("departure_alert", """{"to":"강남역"}""").isFailure)
        assertTrue(ToolParser.parse("departure_alert", """{"to":"강남역","arrive_by":"2026-12-23"}""").isFailure)
        assertTrue(ToolParser.parse("travel_time", """{"to":"강남역","arrive_by":"2026-12-23"}""").isFailure)
    }

    @Test fun compareReport() {
        fun parse(json: String) = ToolParser.parse("compare_report", json)
        assertEquals(Action.CompareReport("버즈", "에어팟", listOf("통화", "배터리"), true), parse("""{"a":"버즈","b":"에어팟","focus":"통화, 배터리"}""").getOrThrow())
        assertEquals(3, (parse("""{"a":"버즈","b":"에어팟","focus":"가,나,다,라"}""").getOrThrow() as Action.CompareReport).focus.size)
        assertEquals(Action.CompareReport("A 요금제", "B 요금제", emptyList(), false), parse("""{"a":"A 요금제","b":"B 요금제","not_product":true}""").getOrThrow())
        assertTrue(parse("""{"a":"버즈","b":"버즈 "}""").isFailure)
        assertTrue(parse("""{"a":"버즈"}""").isFailure)
        assertTrue(parse("""{"a":"${"가".repeat(61)}","b":"버즈"}""").isFailure)
    }
}
