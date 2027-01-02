package eve.core.routine

import eve.core.Action
import eve.core.ToolParser
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class RoutineTimeTest {
    /** 2027-01-01은 금요일. */
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2027, 1, day, hour, minute, 0, 0, ZoneId.of("Asia/Seoul"))
    private fun ms(t: ZonedDateTime) = t.toInstant().toEpochMilli()
    private val night = RoutineTime(23, 0)

    @Test fun asksFromTheTimeUntilTwelveHoursLater() {
        assertFalse(RoutineTimes.due(night, 0, at(1, 10, 59).plusHours(12)))
        assertTrue(RoutineTimes.due(night, 0, at(1, 23)))
        assertTrue(RoutineTimes.due(night, 0, at(2, 7)))
        assertFalse(RoutineTimes.due(night, 0, at(2, 11)))
    }

    @Test fun asksOncePerTurn() {
        assertFalse(RoutineTimes.due(night, ms(at(1, 23, 5)), at(2, 7)))
        assertTrue(RoutineTimes.due(night, ms(at(1, 23, 5)), at(2, 23)))
        assertTrue(RoutineTimes.due(night, ms(at(2, 7)), at(2, 23)))
    }

    @Test fun ignoresTurnsBeforeItWasSet() {
        assertFalse(RoutineTimes.due(night.copy(since = ms(at(1, 23, 30))), 0, at(1, 23, 40)))
        assertTrue(RoutineTimes.due(night.copy(since = ms(at(1, 23, 30))), 0, at(2, 23, 40)))
    }

    @Test fun dayIsTheDayItWasDueNotTheDayOfUnlock() {
        val friday = night.copy(days = listOf(6))
        assertTrue(RoutineTimes.due(friday, 0, at(2, 1)))
        assertFalse(RoutineTimes.due(friday, 0, at(2, 23, 30)))
    }

    @Test fun labels() {
        assertEquals("매일 23:00", RoutineTimes.label(night))
        assertEquals("평일 07:05", RoutineTimes.label(RoutineTime(7, 5, listOf(2, 3, 4, 5, 6))))
        assertEquals("주말 09:00", RoutineTimes.label(RoutineTime(9, 0, listOf(7, 1))))
        assertEquals("월·수·일 09:00", RoutineTimes.label(RoutineTime(9, 0, listOf(1, 4, 2))))
    }

    private val check = Routine("r", "원신 출석", listOf("출석체크", "매일 퀘스트"), "pkg", emptyList())

    @Test fun settingATimeDoesNotRunTheRoutine() {
        for (said in listOf("매일 밤 11시에 출석체크 해줘", "평일마다 출석체크", "일곱 시 반에 출석체크 해 줘", "출석체크 이제 묻지 마"))
            assertNull(matchRoutine(said, listOf(check)), said)
        for (said in listOf("출석체크 해줘", "매일 퀘스트 해줘", "출석체크 다시 해줘"))
            assertNotNull(matchRoutine(said, listOf(check)), said)
    }

    @Test fun parsesTool() {
        assertEquals(Action.ScheduleRoutine("원신 출석", RoutineTime(23, 0, listOf(2, 6))),
            ToolParser.parse("schedule_routine", """{"name":"원신 출석","hour":23,"days":[6,2,2]}""").getOrThrow())
        assertEquals(Action.ScheduleRoutine("원신 출석", null), ToolParser.parse("schedule_routine", """{"name":"원신 출석","off":true}""").getOrThrow())
        assertTrue(ToolParser.parse("schedule_routine", """{"name":"원신 출석"}""").isFailure)
        assertTrue(ToolParser.parse("schedule_routine", """{"name":"원신 출석","hour":24}""").isFailure)
    }

    @Test fun survivesSavingAndOldFiles() {
        val r = check.copy(time = night.copy(since = 5))
        assertEquals(listOf(r), decodeRoutines(encodeRoutines(listOf(r))))
        assertNull(decodeRoutines("""[{"id":"a","name":"b","triggers":[],"packageName":"p","steps":[]}]""").single().time)
        assertTrue("물어보는 때: 매일 23:00" in routineSummary(listOf(r)))
    }
}
