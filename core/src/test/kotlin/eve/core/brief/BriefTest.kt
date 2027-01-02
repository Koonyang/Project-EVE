package eve.core.brief

import eve.core.calendar.CalEvent
import eve.core.calendar.allDayUtcMillis
import eve.core.calendar.ref
import eve.core.game.GameBrief
import eve.core.life.LifeBook
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.life.SpendCategory
import eve.core.perk.Perk
import eve.core.perk.PerkAlerts
import eve.core.perk.PerkBook
import eve.core.perk.PerkKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BriefTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val now = LocalDateTime.of(2027, 1, 2, 7, 30)
    private val today = now.toLocalDate()

    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun event(id: Long, h: Int, m: Int, title: String, day: LocalDate = today, hours: Long = 1) =
        ms(day.atTime(h, m)).let { CalEvent(id, it, it + hours * 3_600_000, title, false) }
    private fun coupon(id: String, name: String, until: LocalDate) = Perk(id, PerkKind.COUPON, name, "2천 원 할인", until = until.toString())
    private fun spend(id: String, day: LocalDate, won: Double) = LifeEntry(id, day.toString(), 1, LifeKind.SPEND, "점심", won, "원", SpendCategory.FOOD)
    private fun write(d: BriefData) = BriefText.write(d, now, zone)

    @Test fun showsOnceEachMorning() {
        assertTrue(BriefTime.due(now, null))
        assertTrue(BriefTime.due(now, "2027-01-01"))
        assertFalse(BriefTime.due(now, "2027-01-02"))
        assertTrue(BriefTime.due(today.atTime(5, 0), null))
        assertFalse(BriefTime.due(today.atTime(4, 59), null))
        assertFalse(BriefTime.due(today.atTime(12, 0), null))
        assertEquals(today.atTime(8, 0), BriefTime.nextFallback(now))
        assertEquals(today.plusDays(1).atTime(8, 0), BriefTime.nextFallback(today.atTime(8, 0)))
    }

    @Test fun putsEverythingOnOneCard() {
        val dentist = event(1, 10, 0, "치과")
        val b = assertNotNull(write(BriefData(
            Weather(3, 9, "오후에 비", true), listOf(event(2, 19, 0, "지수랑 저녁"), dentist), mapOf(dentist.ref to ms(today.atTime(9, 20))),
            PerkBook(listOf(coupon("a", "CU 쿠폰", today))), LifeBook(listOf(spend("1", today.minusDays(1), 23_000.0), spend("2", today, 5_000.0))),
        )))
        assertEquals("1월 2일 토요일 · 3~9° · 오후에 비, 우산 챙기세요", b.title)
        assertEquals(listOf("일정  10:00 치과 (9:20 출발)", "\u3000\u3000  19:00 지수랑 저녁", "혜택  CU 쿠폰 오늘까지", "지출  어제 23,000원 · 이번 달 28,000원"), b.lines)
        assertEquals(setOf("a"), b.perkIds)
        assertTrue("우산 챙기세요" in b.spoken && "치과" in b.spoken)
    }

    @Test fun gameComesFirst() {
        val b = assertNotNull(write(BriefData(Weather(3, 9, "맑음", false), games = listOf(GameBrief("원신", "원신 레진 96/200 · 21:30에 꽉 참", listOf("변환기 쓸 수 있음"), 0.4f)))))
        assertEquals("원신 레진 96/200 · 21:30에 꽉 참", b.title)
        assertEquals(listOf("변환기 쓸 수 있음", "1월 2일 토요일 · 3~9° · 맑음"), b.lines)
        assertTrue("원신 레진 96, 21:30에 꽉 참. 변환기 쓸 수 있음." in b.spoken, b.spoken)
    }

    @Test fun fullerGameComesFirst() {
        val b = assertNotNull(write(BriefData(games = listOf(GameBrief("원신", "원신 레진 1/200 · 꽉", listOf("가"), 0.1f), GameBrief("실버 팰리스", "실버 팰리스 기력 240/240 · 꽉 참", emptyList(), 1f)))))
        assertEquals("실버 팰리스 기력 240/240 · 꽉 참", b.title)
        assertEquals("실버 팰리스", b.topGame)
        assertEquals(listOf("원신 레진 1/200 · 꽉", "가", "1월 2일 토요일"), b.lines)
        assertTrue("기력 240, 꽉 참. 원신 레진 1, 꽉. 가." in b.spoken, b.spoken)
    }

    @Test fun leavesOutWhatIsMissing() {
        assertNull(write(BriefData()))
        assertNull(write(BriefData(events = emptyList(), perks = PerkBook(), life = LifeBook())))
        val b = assertNotNull(write(BriefData(events = listOf(event(1, 10, 0, "치과")))))
        assertEquals("1월 2일 토요일", b.title)
        assertEquals(listOf("일정  10:00 치과"), b.lines)
    }

    @Test fun onlyTodaysRemainingEventsOnce() {
        val allDay = allDayUtcMillis(today).let { CalEvent(9, it, it + 86_400_000, "생일", true) }
        val b = assertNotNull(write(BriefData(events = listOf(
            event(1, 6, 0, "끝난 운동"), event(2, 10, 0, "회의"), event(3, 10, 0, "회의"), event(4, 11, 0, "거절").copy(declined = true),
            event(5, 11, 0, "숨김").copy(hidden = true), event(6, 9, 0, "내일", today.plusDays(1)), allDay, event(7, 22, 0, "야간 근무", today.minusDays(1), 12),
        ))))
        assertEquals(listOf("일정  종일 생일", "\u3000\u3000  진행 중 야간 근무", "\u3000\u3000  10:00 회의"), b.lines)
    }

    @Test fun longListsAreCut() {
        val b = assertNotNull(write(BriefData(
            events = (1..6L).map { event(it, 10 + it.toInt(), 0, "일정$it") },
            perks = PerkBook((0..5).map { coupon("$it", "쿠폰$it", today.plusDays(it.toLong())) }),
        )))
        assertEquals("\u3000\u3000  외 2개", b.lines[4])
        assertEquals(setOf("0", "1", "2", "3"), b.perkIds, "3일 안에 끝나는 것만")
        assertEquals(9, b.lines.size)
    }

    @Test fun pastLeaveTimeIsNotShown() {
        val e = event(1, 8, 0, "출근")
        assertEquals(listOf("일정  8:00 출근"), write(BriefData(events = listOf(e), leaves = mapOf(e.ref to ms(today.atTime(7, 0)))))!!.lines)
    }

    @Test fun shownPerksAreNotToldAgainAtTen() {
        val book = PerkBook(listOf(coupon("a", "오늘", today), coupon("b", "안 보인 것", today), coupon("c", "모레", today.plusDays(2))))
        val marked = PerkAlerts.markShown(book, setOf("a", "c"), now)
        assertEquals(listOf("b"), PerkAlerts.due(marked, today.atTime(10, 1)).map { it.id })
        assertEquals(listOf("c"), PerkAlerts.due(marked, today.plusDays(2).atTime(10, 1)).filter { it.id == "c" }.map { it.id }, "마지막 날에는 다시 알린다")
    }
}
