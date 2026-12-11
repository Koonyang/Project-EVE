package eve.core.routine

import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import org.junit.jupiter.api.Test

class NodeFinderTest {
    private fun n(
        text: String? = null, desc: String? = null, id: String? = null,
        clickable: Boolean = true, password: Boolean = false, children: List<UiNode> = emptyList(),
    ) = UiNode(text, desc, id, "android.widget.TextView", clickable, false, password, intArrayOf(0, 0, 10, 10), children)

    private fun root(vararg c: UiNode) = UiNode(null, null, null, "FrameLayout", false, false, false, intArrayOf(0, 0, 100, 100), c.toList())

    @Test fun stepForPrefersIdText() {
        val tab = n("수강중", id = "a:id/tab")
        val step = stepFor(root(n("홈"), tab), tab)!!
        assertEquals(MatchLevel.ID_TEXT, step.level)
        assertEquals(0, step.occurrence)
        assertEquals("수강중", step.text)
    }

    @Test fun stepForCountsOccurrence() {
        val third = n("재생")
        val step = stepFor(root(n("재생"), n("재생"), third), third)!!
        assertEquals(MatchLevel.TEXT, step.level)
        assertEquals(2, step.occurrence)
    }

    @Test fun stepForUsesChildTextWhenEmpty() {
        val parent = n(children = listOf(n("내 강의실", clickable = false)))
        assertEquals("내 강의실", stepFor(root(parent), parent)!!.text)
    }

    @Test fun stepForSkipsPassword() {
        val pw = n("abc", password = true)
        assertNull(stepFor(root(pw), pw))
    }

    @Test fun findNormalizesWhitespace() {
        val target = n(" 내\n강의실 ")
        assertSame(target, findNode(root(n("홈"), target), RoutineStep(text = "내 강의실", level = MatchLevel.TEXT)))
    }

    @Test fun findUsesOccurrence() {
        val second = n("재생")
        assertSame(second, findNode(root(n("재생"), second), RoutineStep(text = "재생", level = MatchLevel.TEXT, occurrence = 1)))
    }

    @Test fun findFallsBackToLowerLevel() {
        val target = n("수강중", id = "other")
        val step = RoutineStep(text = "수강중", viewId = "x", level = MatchLevel.ID_TEXT)
        assertSame(target, findNode(root(target), step, fallback = true))
    }

    @Test fun strictDoesNotFallBack() {
        val target = n("수강중", id = "other")
        assertNull(findNode(root(target), RoutineStep(text = "수강중", viewId = "x", level = MatchLevel.ID_TEXT)))
    }

    @Test fun fallbackNeverUsesIdOnlyForLabeledStep() {
        val wrongRow = n("아빠", id = "a:id/name")
        assertNull(findNode(root(wrongRow), RoutineStep(text = "엄마", viewId = "a:id/name", level = MatchLevel.ID_TEXT), fallback = true))
    }

    @Test fun resolveStrictIgnoresWeakMatch() {
        val wrongRow = n("아빠", id = "a:id/name")
        val steps = listOf(RoutineStep(text = "엄마", viewId = "a:id/name", level = MatchLevel.ID_TEXT))
        assertEquals(StepResolution.Missing, resolveStep(root(wrongRow), steps, 0))
    }

    @Test fun occurrenceOutOfRangeUsesFirst() {
        val only = n("재생")
        assertSame(only, findNode(root(only), RoutineStep(text = "재생", level = MatchLevel.TEXT, occurrence = 5)))
    }

    @Test fun clickTargetClimbsToAncestor() {
        val child = n("라벨", clickable = false)
        val parent = n(children = listOf(child))
        val r = root(parent)
        assertSame(parent, clickTarget(r, child))
    }

    @Test fun resolveSkipsPopupStep() {
        val room = n("내 강의실")
        val steps = listOf(RoutineStep(text = "광고 닫기", level = MatchLevel.TEXT), RoutineStep(text = "내 강의실", level = MatchLevel.TEXT))
        val res = resolveStep(root(room), steps, 0)
        assertIs<StepResolution.Skipped>(res)
        assertEquals(1, res.nextIndex)
        assertSame(room, res.node)
    }

    @Test fun resolveLastStepMissingIsMissing() {
        val res = resolveStep(root(n("홈")), listOf(RoutineStep(text = "A", level = MatchLevel.TEXT)), 0)
        assertEquals(StepResolution.Missing, res)
    }

    @Test fun codecRoundTripAndBadJson() {
        val list = listOf(Routine("1", "인강", listOf("인강"), "com.hackers", listOf(RoutineStep(text = "내 강의실", level = MatchLevel.TEXT))))
        assertEquals(list, decodeRoutines(encodeRoutines(list)))
        assertEquals(emptyList(), decodeRoutines("{"))
        assertNotNull(decodeRoutines(""))
    }
}
