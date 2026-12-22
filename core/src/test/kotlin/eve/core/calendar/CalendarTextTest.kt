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
}
