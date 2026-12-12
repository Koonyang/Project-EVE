package eve.core.routine


import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SwipeStepTest {
    @Test
    fun `쓸어 넘기기를 비율 좌표로 저장`() {
        val s = swipeStep(500, 1600, 500, 400, 250, 1000, 2000)
        assertEquals(MatchLevel.SWIPE, s.level)
        assertEquals(listOf(500, 800, 500, 200), listOf(s.x, s.y, s.x2, s.y2))
        assertEquals(250L, s.ms)
    }

    @Test
    fun `손가락이 위로 가면 아래로 스크롤`() {
        assertEquals("아래로 스크롤", swipeStep(500, 1600, 500, 400, 250, 1000, 2000).label())
        assertEquals("위로 스크롤", swipeStep(500, 400, 500, 1600, 250, 1000, 2000).label())
    }

    @Test
    fun `스크롤 단계는 버튼으로 찾지 않고 AI 목표에 방향으로 들어감`() {
        val swipe = swipeStep(500, 1600, 500, 400, 250, 1000, 2000)
        val root = UiNode(null, null, null, null, false, false, false, intArrayOf(0, 0, 1000, 2000))
        assertEquals(null, findNode(root, swipe, fallback = true))
        val r = Routine("1", "출석", listOf("출석"), "com.x", listOf(swipe, RoutineStep(text = "출석", level = MatchLevel.TEXT)))
        assertTrue(fallbackGoal(r, 0).contains("1) 아래로 스크롤"))
    }

    @Test
    fun `예전 저장 데이터도 읽힘`() {
        val r = Routine("1", "a", listOf("a"), "p", listOf(swipeStep(1, 2, 3, 4, 5, 1000, 1000)))
        assertEquals(r, decodeRoutines(encodeRoutines(listOf(r))).single())
        assertEquals(1, decodeRoutines("""[{"id":"1","name":"a","triggers":[],"packageName":"p","steps":[{"text":"x","level":"TEXT"}]}]""").size)
    }
}
