package eve.core.routine

import eve.core.systemPrompt
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class TriggerTest {
    private fun r(name: String, vararg t: String) = Routine(name, name, t.toList(), "pkg", emptyList())

    @Test fun matchesContained() {
        val a = r("인강", "인강")
        assertEquals(a, matchRoutine("인강 틀어줘", listOf(a)))
    }

    @Test fun ignoresSpacesAndPunct() {
        val a = r("인강", "인강")
        assertEquals(a, matchRoutine("인 강, 틀어줘!", listOf(a)))
    }

    @Test fun longestTriggerWins() {
        val a = r("A", "강의")
        val b = r("B", "인강의")
        assertEquals(b, matchRoutine("인강의 틀어", listOf(a, b)))
    }

    @Test fun tieGoesToAi() = assertNull(matchRoutine("인강 틀어", listOf(r("A", "인강"), r("B", "인강"))))

    @Test fun blankTriggerNeverMatches() = assertNull(matchRoutine("아무 말", listOf(r("A", "", " "))))

    @Test fun emptyListNull() = assertNull(matchRoutine("인강", emptyList()))

    @Test fun summaryEmptyWhenNoRoutines() = assertEquals("", routineSummary(emptyList()))

    @Test fun summaryListsRoutines() =
        assertEquals("등록된 루틴(run_routine으로 실행): 인강(부르는 말: 인강, 강의)", routineSummary(listOf(r("인강", "인강", "강의"))))

    @Test fun promptIncludesSummary() {
        val p = systemPrompt(ZonedDateTime.now(), Locale.KOREA, "빌레", routines = "등록된 루틴(run_routine으로 실행): 인강")
        assertTrue(p.contains("- 등록된 루틴(run_routine으로 실행): 인강"))
    }
}
