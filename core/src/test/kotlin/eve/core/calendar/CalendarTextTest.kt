package eve.core.calendar

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CalendarTextTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(h: Int, m: Int = 0, d: Int = 25) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun ev(id: Long, b: Long, e: Long, title: String = "회의", allDay: Boolean = false, place: String? = null) =
        CalEvent(id, b, e, title, allDay, place)

    @Test fun parsesDate() = assertEquals(at(0) to true, parseWhen("2026-12-25", zone))
    @Test fun parsesDateTime() = assertEquals(at(15) to false, parseWhen("2026-12-25T15:00", zone))
    @Test fun rejectsGarbage() {
        assertNull(parseWhen("내일", zone))
        assertNull(parseWhen("2026-13-01", zone))
    }

    @Test fun formatsTimed() {
        val b = at(15)
        assertEquals("[1@$b] 12/25(금) 15:00-16:00 회의 @강남", formatEvents(listOf(ev(1, b, at(16), place = "강남")), zone))
    }

    @Test fun formatsAllDayInUtc() {
        val d = LocalDate.of(2026, 12, 25)
        val b = allDayUtcMillis(d)
        val line = formatEvents(listOf(ev(2, b, allDayUtcMillis(d.plusDays(1)), "휴가", allDay = true)), zone)
        assertTrue(line.contains("12/25(금) 종일 휴가"), line)
    }

    @Test fun emptyGivesNone() = assertEquals("일정 없음", formatEvents(emptyList(), zone))

    @Test fun capsAtThirty() {
        val many = (1..35).map { ev(it.toLong(), at(9), at(10)) }
        assertTrue(formatEvents(many, zone).endsWith("외 5개"))
    }

    @Test fun overlapDetects() {
        val list = listOf(ev(1, at(15), at(16)), ev(2, allDayUtcMillis(LocalDate.of(2026, 12, 25)), allDayUtcMillis(LocalDate.of(2026, 12, 26)), allDay = true))
        assertEquals(listOf(1L), overlaps(list, at(15, 30), at(16, 30)).map { it.eventId })
        assertEquals(emptyList<Long>(), overlaps(list, at(16), at(17)).map { it.eventId })
    }

    @Test fun refRoundTrip() {
        assertEquals(12L to 345L, parseRef("12@345"))
        assertNull(parseRef("x"))
        assertEquals("7@9", ev(7, 9, 10).ref)
    }

    @Test fun repeatRules() {
        assertEquals("FREQ=WEEKLY", repeatRule("weekly"))
        assertNull(repeatRule(null))
        assertNull(repeatRule("none"))
        assertFailsWith<IllegalArgumentException> { repeatRule("hourly") }
    }

    @Test fun storeWhenAllDayIsUtcMidnight() =
        assertEquals(allDayUtcMillis(LocalDate.of(2026, 12, 25)) to true, storeWhen("2026-12-25", zone))

    @Test fun storeWhenTimedIsLocal() = assertEquals(at(15) to false, storeWhen("2026-12-25T15:00", zone))

    @Test fun defaultEndTimedOneHour() = assertEquals(at(16), defaultEnd(at(15), false))

    @Test fun defaultEndAllDayOneDay() =
        assertEquals(allDayUtcMillis(LocalDate.of(2026, 12, 26)), defaultEnd(allDayUtcMillis(LocalDate.of(2026, 12, 25)), true))

    @Test fun windowDropsNeighborAllDayAndMidnightEnd() {
        val d22 = LocalDate.of(2026, 12, 22)
        val yesterdayAllDay = ev(1, allDayUtcMillis(d22.minusDays(1)), allDayUtcMillis(d22), "어제", allDay = true)
        val todayAllDay = ev(2, allDayUtcMillis(d22), allDayUtcMillis(d22.plusDays(1)), "오늘", allDay = true)
        val tomorrowAllDay = ev(3, allDayUtcMillis(d22.plusDays(1)), allDayUtcMillis(d22.plusDays(2)), "내일", allDay = true)
        val endsAtMidnight = ev(4, at(22, d = 21), at(0, d = 22))
        val timedToday = ev(5, at(9, d = 22), at(10, d = 22))
        val kept = inWindow(listOf(yesterdayAllDay, todayAllDay, tomorrowAllDay, endsAtMidnight, timedToday), d22, d22, zone)
        assertEquals(listOf(2L, 5L), kept.map { it.eventId })
        val ny = ZoneId.of("America/New_York")
        assertEquals(listOf(2L), inWindow(listOf(yesterdayAllDay, todayAllDay, tomorrowAllDay), d22, d22, ny).map { it.eventId })
    }

    @Test fun timesSwitchTimedToAllDayUsesDefaultLength() {
        val e = ev(1, at(14), at(15))
        val day = allDayUtcMillis(LocalDate.of(2026, 12, 25))
        assertEquals(day to allDayUtcMillis(LocalDate.of(2026, 12, 26)), newTimes(e, day, true, null))
    }

    @Test fun timesSwitchAllDayToTimedOneHour() {
        val e = ev(1, allDayUtcMillis(LocalDate.of(2026, 12, 25)), allDayUtcMillis(LocalDate.of(2026, 12, 26)), allDay = true)
        assertEquals(at(10) to at(11), newTimes(e, at(10), false, null))
    }

    @Test fun timesSameKindKeepsLength() {
        val e = ev(1, at(14), at(16))
        assertEquals(at(15) to at(17), newTimes(e, at(15), false, null))
        assertEquals(e.begin to e.end, newTimes(e, null, null, null))
    }

    @Test fun allDayEndDateIsInclusive() {
        assertEquals(allDayUtcMillis(LocalDate.of(2026, 12, 28)), storeEnd("2026-12-27", zone))
        assertEquals(at(16), storeEnd("2026-12-25T16:00", zone))
    }

    @Test fun describesMultiDayAllDay() {
        val e = ev(1, allDayUtcMillis(LocalDate.of(2026, 12, 25)), allDayUtcMillis(LocalDate.of(2026, 12, 28)), "휴가", allDay = true)
        assertEquals("12/25(금)~12/27(일) 종일 휴가", describe(e, zone))
    }

    @Test fun yearlyStartsAtTheNextOne() {
        val today = LocalDate.parse("2026-12-25")
        fun next(start: String, end: String? = null, repeat: String? = "yearly", on: LocalDate = today) = nextYearly(start, end, repeat, on)
        assertEquals("2027-01-03" to "2027-01-03", next("2026-01-03", "2026-01-03"))
        assertEquals("2027-01-03" to null, next("2025-01-03"))
        assertEquals("2027-01-03T18:00" to "2027-01-03T20:00", next("2026-01-03T18:00", "2026-01-03T20:00"))
        assertEquals("2026-12-31" to "2027-01-01", next("2025-12-31", "2026-01-01")) // 해를 넘기는 일정
        assertEquals("2027-01-03" to "2027-01-04", next("2026-01-03", "2027-01-04"))
        assertEquals("2028-02-29" to null, next("2024-02-29", on = LocalDate.parse("2025-06-01")))
        // 그대로 두는 것: 오늘, 앞날, 직접 말한 옛 해, 매년이 아닌 것
        for (d in listOf("2026-12-25", "2027-01-03", "2020-05-01")) assertEquals(d to null, next(d))
        for (r in listOf(null, "none", "monthly")) assertEquals("2026-01-03" to null, next("2026-01-03", repeat = r))
    }
}
