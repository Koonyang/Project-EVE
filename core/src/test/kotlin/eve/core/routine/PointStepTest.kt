package eve.core.routine

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PointStepTest {
    private fun n(
        l: Int, t: Int, r: Int, b: Int, text: String? = null, desc: String? = null, id: String? = null,
        clickable: Boolean = true, password: Boolean = false, children: List<UiNode> = emptyList(),
    ) = UiNode(text, desc, id, "android.view.View", clickable, false, password, intArrayOf(l, t, r, b), children)

    private fun root(vararg c: UiNode) = UiNode(null, null, null, "FrameLayout", false, false, false, intArrayOf(0, 0, 1000, 2000), c.toList())

    @Test fun picksSmallestClickableUnderFinger() {
        val btn = n(100, 100, 300, 200, text = "강의 듣기")
        val step = stepAt(root(n(0, 0, 1000, 1000, text = "목록", children = listOf(btn))), 150, 150, 1000, 2000)!!
        assertEquals("강의 듣기", step.text)
        assertEquals(150, step.x)
        assertEquals(75, step.y)
    }

    @Test fun unlabeledButtonBecomesPoint() {
        val icon = n(100, 100, 200, 200)
        val step = stepAt(root(icon), 150, 150, 1000, 2000)!!
        assertEquals(MatchLevel.POINT, step.level)
        assertEquals(150, step.x)
        assertEquals(75, step.y)
    }

    @Test fun emptyTreeBecomesPoint() {
        val step = stepAt(root(), 500, 1000, 1000, 2000)!!
        assertEquals(MatchLevel.POINT, step.level)
        assertEquals(500, step.x)
        assertEquals(500, step.y)
    }

    @Test fun hugeClickableContainerIsNotAButton() {
        val web = n(0, 0, 1000, 2000, id = "a:id/webview")
        assertEquals(MatchLevel.POINT, stepAt(root(web), 400, 400, 1000, 2000)!!.level)
    }

    @Test fun labelUnderFingerUsedWhenNoClickable() {
        val label = n(100, 100, 300, 200, text = "이어보기", clickable = false)
        assertEquals("이어보기", stepAt(root(label), 150, 150, 1000, 2000)!!.text)
    }

    @Test fun passwordUnderFingerIsSkipped() {
        assertNull(stepAt(root(n(100, 100, 300, 200, password = true)), 150, 150, 1000, 2000))
    }

    @Test fun pointLabelAndNeverMatchesNode() {
        val step = RoutineStep(level = MatchLevel.POINT, x = 120, y = 340)
        assertEquals("화면 위치 (120, 340)", step.label())
        assertNull(findNode(root(n(0, 0, 10, 10, text = "x")), step, fallback = true))
    }

    @Test fun oldJsonWithoutPointDecodes() {
        val json = """[{"id":"1","name":"a","triggers":[],"packageName":"p","steps":[{"text":"홈","level":"TEXT"}]}]"""
        val s = decodeRoutines(json).single().steps.single()
        assertNull(s.x)
        assertNull(s.pkg)
    }

    @Test fun fallbackGoalListsRemainingSteps() {
        val r = Routine("1", "인강", listOf("인강"), "p", listOf(
            RoutineStep(text = "내 강의실", level = MatchLevel.TEXT),
            RoutineStep(level = MatchLevel.POINT, x = 500, y = 600),
            RoutineStep(contentDesc = "재생", level = MatchLevel.DESC),
        ))
        val goal = fallbackGoal(r, 1)
        assertTrue("인강" in goal)
        assertTrue("내 강의실" !in goal)
        assertTrue("1) 화면 위치 (500, 600)" in goal)
        assertTrue("2) '재생'" in goal)
    }
}
