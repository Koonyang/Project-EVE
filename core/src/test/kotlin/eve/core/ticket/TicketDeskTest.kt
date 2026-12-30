package eve.core.ticket

import eve.core.Action
import eve.core.ToolParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

class TicketDeskTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val now = LocalDateTime.of(2026, 12, 30, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private val w = TicketWatch("a", "김포공항", "가평", "2026-12-30", "18:00", "20:00")
    private fun seen(vararg r: Pair<String, Int?>) = BusCheck.Seen("김포공항", "가평", r.map { BusRow(it.first, it.second) })
    private fun after(w: TicketWatch, c: BusCheck, at: Long = now) = TicketDesk.after(w, c, at, zone)

    @Test fun ringsOnlyForTheWindowAndEnoughSeats() {
        val (next, alert) = after(w, seen("15:00" to 9, "18:20" to 1, "20:00" to 0, "22:00" to 5))
        assertEquals(listOf(BusRow("18:20", 1)), assertIs<TicketAlert.Found>(alert).rows)
        assertTrue(next!!.paused)
        assertNull(after(w.copy(seats = 2), seen("18:20" to 1)).second)
    }

    @Test fun keepsQuietAboutTheSameSeatButRingsAgainWhenItReopens() {
        val told = after(w, seen("18:20" to 1)).first!!.copy(paused = false)
        val (still, quiet) = after(told, seen("18:20" to 3))
        assertNull(quiet)
        assertNotNull(after(still!!, seen("18:20" to 3, "20:00" to 1)).second)
        val sold = after(still, seen("18:20" to 0)).first!!
        assertNotNull(after(sold, seen("18:20" to 1)).second)
    }

    @Test fun unreadableSeatIsNotAnEmptySeat() = assertNull(after(w, seen("18:20" to null, "20:00" to 0)).second)

    @Test fun tellsOnceAfterThreeFailuresAndSlowsDown() {
        var cur = w
        val alerts = (1..5).map { val (n, a) = after(cur, BusCheck.Failed("x")); cur = n!!; a }
        assertEquals(listOf(false, false, true, false, false), alerts.map { it != null })
        assertEquals(now + TicketDesk.SLOW_MS, cur.nextAt)
        val ok = after(cur, seen("18:20" to 0)).first!!
        assertEquals(0 to now + TicketDesk.EVERY_MS, ok.fails to ok.nextAt)
    }

    @Test fun blockEndsTheWatchAndSaysSo() {
        val (next, alert) = after(w, BusCheck.Blocked)
        assertNull(next)
        assertIs<TicketAlert.Trouble>(alert)
    }

    @Test fun departedBusIsNotAVacancy() {
        val at = LocalDateTime.of(2026, 12, 30, 18, 30).atZone(zone).toInstant().toEpochMilli()
        assertNull(after(w, seen("18:20" to 4), at).second)
    }

    @Test fun startSaysWhatItSaw() {
        fun start(c: BusCheck) = TicketDesk.start(w, c, now, zone)
        assertNull(start(seen("18:20" to 3)).watch)
        assertTrue("이미 자리" in start(seen("18:20" to 3)).reply)
        assertNotNull(start(seen("18:20" to 0)).watch)
        assertTrue("안 보여" in start(seen("13:20" to 3)).reply)
        assertNotNull(start(BusCheck.Failed("조회에서 막힘")).watch)
        assertNull(start(BusCheck.Blocked).watch)
        val which = start(BusCheck.WhichTerminal("부산", listOf("강릉시외", "부산동부", "부산서부")))
        assertNull(which.watch)
        assertTrue("부산동부 / 부산서부" in which.reply && "강릉" !in which.reply)
    }

    @Test fun refusesWhatCannotBeWatched() {
        val a = Action.TicketWatchStart("김포공항", "가평", "2026-12-30", "18:00", "20:00")
        val at = LocalDateTime.of(2026, 12, 30, 12, 0)
        assertNull(TicketDesk.refuse(a, TicketBook(), at))
        assertNotNull(TicketDesk.refuse(a.copy(start = "21:00"), TicketBook(), at))
        assertNotNull(TicketDesk.refuse(a.copy(start = "09:00", end = "10:00"), TicketBook(), at))
        assertNotNull(TicketDesk.refuse(a.copy(date = "2027-02-01"), TicketBook(), at))
        val full = TicketBook((1..5).map { w.copy(id = "$it", end = "19:0$it") })
        assertNotNull(TicketDesk.refuse(a, full, at))
        assertNull(TicketDesk.refuse(a.copy(end = "19:01"), full, at)) // 같은 감시는 바꿔 넣는다
    }

    @Test fun stopsByPlaceAndAsksWhenUnclear() {
        val book = TicketBook(listOf(w, w.copy(id = "b", to = "속초")))
        assertEquals(setOf("b"), TicketDesk.stop(book, "속초").first)
        assertTrue(TicketDesk.stop(book, "김포공항").first.isEmpty())
        assertEquals(2, TicketDesk.stop(book, "전부").first.size)
        assertTrue("가진 것" in TicketDesk.stop(book, "부산").second)
    }

    @Test fun bookKnowsWhatIsNext() {
        val book = TicketBook(listOf(w.copy(nextAt = 50), w.copy(id = "b", nextAt = 20, paused = true), w.copy(id = "c", nextAt = 30)))
        assertEquals(30, book.nextAt())
        assertEquals("c", book.due(40)!!.id)
        assertNull(book.due(10))
        assertTrue(book.prune(w.endsAt(zone) + 1, zone).watches.isEmpty())
    }

    // ---- 화면 읽기 ----
    private val day = LocalDate.of(2026, 12, 30)
    private fun read(json: String) = BusPage.read(JsonPrimitive(json).toString(), day)
    private fun done(rows: String, label: String = "현재 선택된 날짜 : 2026년12월30일수요일") =
        """{"step":"done","listed":true,"from":"김포공항","to":"가평","day":"$label","rows":[$rows]}"""

    @Test fun readsTheTimetable() {
        assertEquals(
            BusCheck.Seen("김포공항", "가평", listOf(BusRow("13:20", 15), BusRow("15:00", 0), BusRow("16:40", 2), BusRow("18:20", null))),
            read(done("""{"time":"13:20","seat":"15석"},{"time":"15:00","seat":"매진"},{"time":"16:40","seat":"","label":"경유, 2석 남음"},{"time":"18:20","seat":"?"}""")),
        )
    }

    @Test fun neverTurnsAnUnreadPageIntoSoldOut() {
        assertIs<BusCheck.Failed>(BusPage.read("null", day))
        assertIs<BusCheck.Failed>(read(done("""{"time":"13:20","seat":"15석"}""", "현재 선택된 날짜 : 2026년12월31일목요일")))
        assertIs<BusCheck.Failed>(read(done("""{"time":"13:20","seat":"?"}""")))
        assertEquals(BusCheck.Failed("날짜 고르기에서 막힘"), read("""{"step":"date","error":"day"}"""))
        assertEquals(BusCheck.WhichTerminal("부산", listOf("부산동부")), read("""{"step":"to","error":"name","asked":"부산","names":["부산동부"]}"""))
        assertEquals(BusCheck.Seen("김포공항", "가평", emptyList()), read(done("")))
    }

    @Test fun spokenNameCannotBreakTheScript() {
        assertTrue("(\"a\\\"b\",\"가평\",'2026-12-30')" in BusPage.script("a\"b", "가평", day))
    }

    @Test fun parsesTheTool() {
        assertEquals(Action.TicketWatchStart("동서울", "속초", "2026-12-26", "09:00", "20:00", 2),
            ToolParser.parse("ticket_watch", """{"from":"동서울","to":"속초","date":"2026-12-26","start":"9:00","end":"20:00","seats":2}""").getOrThrow())
        assertTrue(ToolParser.parse("ticket_watch", """{"from":"동서울","to":"속초","date":"2026-12-26","start":"저녁","end":"20:00"}""").isFailure)
    }
}
