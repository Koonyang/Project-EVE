package eve.core.screen

import eve.core.axiom.SuggestionBody
import eve.core.routine.MatchLevel
import eve.core.routine.Routine
import eve.core.routine.UiNode
import eve.core.routine.swipeDirection
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class LearnedRoutineTest {
    private fun btn(text: String, l: Int) = UiNode(text, null, null, "Button", true, false, false, intArrayOf(l, 0, l + 100, 100))
    private val root = UiNode(null, null, null, "Frame", false, false, false, intArrayOf(0, 0, 1000, 1000), listOf(btn("내 강의실", 0), btn("수강중", 200)))
    private fun view() = describeScreen(root, "앱", 1000, 1000)
    private fun tap(i: Int) = view().let { v -> TracedAction(ScreenAction.Tap(i), root, v.item(i)) }

    @Test fun tapsBecomeSteps() {
        val steps = LearnedRoutines.steps(listOf(tap(1), TracedAction(ScreenAction.Wait(2), root, null), tap(2)))!!
        assertEquals(listOf("내 강의실", "수강중"), steps.map { it.text })
        assertEquals(MatchLevel.TEXT, steps[0].level)
        assertEquals(50, steps[0].x)
    }

    @Test fun tapXyBecomesPoint() {
        val s = LearnedRoutines.steps(listOf(TracedAction(ScreenAction.TapXY(300, 400, "별"), root, null)))!!.single()
        assertEquals(MatchLevel.POINT, s.level)
        assertEquals(300 to 400, s.x to s.y)
        assertEquals("별", s.text)
    }

    @Test fun scrollBecomesSwipe() {
        val s = LearnedRoutines.steps(listOf(TracedAction(ScreenAction.Scroll(null, up = false), root, null), tap(1)))!!.first()
        assertEquals(MatchLevel.SWIPE, s.level)
        assertEquals("아래로 스크롤", s.swipeDirection())
    }

    @Test fun unsupportedActionsGiveNull() {
        assertNull(LearnedRoutines.steps(listOf(tap(1), TracedAction(ScreenAction.Back, root, null))))
        assertNull(LearnedRoutines.steps(listOf(TracedAction(ScreenAction.TypeText(1, "x"), root, view().item(1)))))
        assertNull(LearnedRoutines.steps(listOf(TracedAction(ScreenAction.Wait(1), root, null))))
        assertNull(LearnedRoutines.steps(emptyList()))
    }

    @Test fun suggestionUsesUtteranceAsTrigger() {
        val steps = LearnedRoutines.steps(listOf(tap(1)))!!
        val s = assertNotNull(LearnedRoutines.suggest("인강 이어보기 틀어줘", "해커스에서 이어보기", "com.hackers", steps, emptyList(), 5L))
        val b = s.body as SuggestionBody.LearnedRoutine
        assertEquals(listOf("인강 이어보기 틀어"), b.triggers)
        assertEquals("해커스에서 이어보기", b.name)
        assertEquals("com.hackers", b.packageName)
        assertEquals(steps, b.steps)
        assertEquals("routine:'해커스에서이어보기'루틴으로저장할까요?", s.key)
    }

    @Test fun noSuggestionWhenRoutineAlreadyMatches() {
        val steps = LearnedRoutines.steps(listOf(tap(1)))!!
        val r = Routine("r", "인강", listOf("인강"), "com.hackers", steps)
        assertNull(LearnedRoutines.suggest("인강 이어보기 틀어줘", "g", "com.hackers", steps, listOf(r), 5L))
    }

    @Test fun repairKeepsRoutineAndStepsBeforeFailure() {
        val old = Routine("r1", "인강", listOf("인강"), "com.hackers", LearnedRoutines.steps(listOf(tap(1), tap(2)))!!)
        val fix = LearnedRoutines.steps(listOf(tap(2)))!!
        val s = assertNotNull(LearnedRoutines.repair(old, failedIndex = 1, fix, 5L))
        val r = (s.body as SuggestionBody.LearnedRoutine).toRoutine { "new" }
        assertEquals("r1", r.id)
        assertEquals(listOf("인강"), r.triggers)
        assertEquals(old.steps.take(1) + fix, r.steps)
    }

    @Test fun toRoutine() {
        val steps = LearnedRoutines.steps(listOf(tap(1)))!!
        val r = SuggestionBody.LearnedRoutine("n", listOf("t"), "p", steps).toRoutine { "id" }
        assertEquals(Routine("id", "n", listOf("t"), "p", steps), r)
    }
}
