package eve.core.calendar

import eve.core.ConfirmGate
import eve.core.EveJson
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CalendarOpsTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(h: Int) = ZonedDateTime.of(2026, 12, 25, h, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val plain = CalEvent(1, at(14), at(15), "팀 회의", false)
    private val day = 24L * 3600 * 1000

    @Test fun recurringNeedsScope() {
        val r = plain.copy(rrule = "FREQ=WEEKLY")
        assertEquals(WritePath.ASK_SCOPE, writePath(r, null, true))
        assertEquals(WritePath.ASK_SCOPE, writePath(r, null, false))
        assertEquals(WritePath.DIRECT, writePath(r, CalScope.THIS, false))
    }

    @Test fun attendeesConfirmWhenVisible() = assertEquals(WritePath.CONFIRM, writePath(plain.copy(hasAttendees = true), null, true))
    @Test fun attendeesDeferWhenHidden() = assertEquals(WritePath.DEFER, writePath(plain.copy(hasAttendees = true), null, false))
    @Test fun plainDirect() = assertEquals(WritePath.DIRECT, writePath(plain, null, false))

    @Test fun prunesAfterSevenDays() {
        val now = 100 * day
        val j = CalendarJournal(
            changes = listOf(CalChange.Added(now - 8 * day, "old", 1), CalChange.Added(now - day, "new", 2)),
            pending = listOf(PendingCalOp("a", now - 8 * day, "delete", plain, summary = "x"), PendingCalOp("b", now - day, "delete", plain, summary = "y")),
        ).pruned(now)
        assertEquals(listOf("new"), j.changes.map { it.summary })
        assertEquals(listOf("b"), j.pending.map { it.id })
    }

    /** at은 되돌리기·알림을 찾는 열쇠라 같은 밀리초에 기록해도 달라야 한다. */
    @Test fun sameMillisecondGetsUniqueAt() {
        val (j1, a) = CalendarJournal().record(CalChange.Added(5, "a", 1))
        val (j2, b) = j1.record(CalChange.Deleted(5, "b", plain))
        val (j3, p) = j2.defer(PendingCalOp("p", 5, "delete", plain, summary = "p"))
        assertEquals(listOf(5L, 6L, 7L), listOf(a.at, b.at, p.at))
        assertEquals(listOf(a, b), j3.changes)
        assertEquals(listOf(p), j3.pending)
        assertEquals(100L, j3.record(CalChange.Updated(100, "c", plain)).second.at)
    }

    @Test fun journalRoundTrip() {
        val j = CalendarJournal(
            changes = listOf(CalChange.Updated(1, "u", plain), CalChange.Deleted(2, "d", plain), CalChange.ExceptionAdded(3, "e", 9)),
            pending = listOf(PendingCalOp("p", 4, "update", plain, start = "2026-12-25T15:00", summary = "s")),
        )
        assertEquals(j, EveJson.decodeFromString(CalendarJournal.serializer(), EveJson.encodeToString(CalendarJournal.serializer(), j)))
    }

    @Test fun summaryMoveTime() =
        assertEquals("12/25(금) 팀 회의 14:00 → 15:00", changeSummary(plain, plain.copy(begin = at(15), end = at(16)), zone))

    @Test fun summaryRename() =
        assertEquals("12/25(금) 팀 회의 → 주간 회의", changeSummary(plain, plain.copy(title = "주간 회의"), zone))

    @Test fun summaryDelete() = assertEquals("삭제: 12/25(금) 14:00-15:00 팀 회의", changeSummary(plain, null, zone))

    @Test fun gateVisibility() {
        val g = ConfirmGate()
        assertFalse(g.uiVisible)
        g.setUiVisible(true)
        assertTrue(g.uiVisible)
    }
}
