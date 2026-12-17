package eve.core.axiom

import eve.core.routine.MatchLevel
import eve.core.routine.Routine
import eve.core.routine.RoutineStep
import eve.core.screen.ScreenOutcome
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class FailuresTest {
    private val day = 24L * 3600 * 1000
    private val r = Routine("r1", "인강", listOf("인강"), "com.hackers", listOf(RoutineStep(text = "a", level = MatchLevel.TEXT)))
    private fun rf(at: Long, step: Int = 2) = FailureEvent(at, FailureKind.ROUTINE, routine = "인강", step = step, label = "수강중", reason = "missing_step")
    private fun sf(at: Long, pkg: String = "com.game") = FailureEvent(at, FailureKind.SCREEN, pkg = pkg, app = "게임", reason = "stuck")

    @Test fun screenReasons() {
        assertEquals("stuck", Failures.screenReason(ScreenOutcome.STUCK))
        assertEquals("max_steps", Failures.screenReason(ScreenOutcome.MAX_STEPS))
        assertEquals("ai_failed", Failures.screenReason(ScreenOutcome.AI_FAILED))
        listOf(ScreenOutcome.DONE, ScreenOutcome.RATE_LIMITED, ScreenOutcome.DECLINED, ScreenOutcome.IMAGE_UNSUPPORTED, ScreenOutcome.TEXT_REPLY, null)
            .forEach { assertNull(Failures.screenReason(it), "$it") }
    }

    @Test fun addPrunesOldAndCaps() {
        val now = 100 * day
        var list = listOf(rf(now - 31 * day))
        list = Failures.add(list, rf(now), now)
        assertEquals(listOf(rf(now)), list)
        repeat(Failures.MAX + 10) { list = Failures.add(list, rf(now + it), now + it) }
        assertEquals(Failures.MAX, list.size)
        assertEquals(now + Failures.MAX + 9, list.last().at)
    }

    @Test fun routineFailingTwiceSuggestsFix() {
        val now = 20 * day
        assertTrue(Failures.suggest(listOf(rf(now)), listOf(r), now).isEmpty())
        val s = Failures.suggest(listOf(rf(now - day), rf(now)), listOf(r), now).single()
        assertEquals(SuggestionBody.FixRoutine("r1"), s.body)
        assertTrue(s.reason.contains("2번") && s.reason.contains("2단계") && s.reason.contains("수강중"))
    }

    @Test fun oldOrDeletedRoutineIgnored() {
        val now = 40 * day
        assertTrue(Failures.suggest(listOf(rf(now - 20 * day), rf(now)), listOf(r), now).isEmpty())
        assertTrue(Failures.suggest(listOf(rf(now), rf(now)), emptyList(), now).isEmpty())
    }

    @Test fun screenFailingThreeTimesSuggestsRecording() {
        val now = 20 * day
        assertTrue(Failures.suggest(listOf(sf(now), sf(now)), emptyList(), now).isEmpty())
        val s = Failures.suggest(listOf(sf(now), sf(now), sf(now), sf(now, "other")), emptyList(), now).single()
        assertEquals(SuggestionBody.NewRoutine("게임", emptyList(), "com.game"), s.body)
    }

    @Test fun clearRemovesResolved() {
        val list = listOf(rf(1), sf(2), sf(3, "other"))
        assertEquals(listOf(sf(2), sf(3, "other")), Failures.clearRoutine(list, "인강"))
        assertEquals(listOf(rf(1), sf(3, "other")), Failures.clearApp(list, "com.game"))
    }

    @Test fun codecSurvivesGarbage() {
        val list = listOf(rf(1), sf(2))
        assertEquals(list, Failures.decode(Failures.encode(list)))
        assertEquals(emptyList(), Failures.decode("{깨짐"))
    }
}
