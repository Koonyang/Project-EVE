package eve.core.gauge

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class GaugeTest {
    /** 눕힌 채 위쪽이 [deg]를 보게 돌린 행렬. */
    private fun flat(deg: Double): FloatArray = Math.toRadians(deg).let { a ->
        floatArrayOf(cos(a).toFloat(), sin(a).toFloat(), 0f, -sin(a).toFloat(), cos(a).toFloat(), 0f, 0f, 0f, 1f)
    }

    @Test fun headingFlatAndUpright() {
        for (d in listOf(0.0, 45.0, 90.0, 200.0, 359.0)) assertEquals(0.0, Compass.turn(d, Compass.heading(flat(d))), 0.01)
        // 세워서 화면이 남쪽을 보면 카메라는 북쪽. x=동, y=위, z=남.
        assertEquals(0.0, Compass.turn(0.0, Compass.heading(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f))), 0.01)
    }

    @Test fun anglesWrapAround() {
        assertEquals(20.0, Compass.turn(350.0, 10.0), 0.01)
        assertEquals(-20.0, Compass.turn(10.0, 350.0), 0.01)
        assertEquals(0.0, Compass.turn(0.0, Compass.mean(listOf(350.0, 10.0))!!), 0.01)
        assertEquals(354.0, Compass.smooth(350.0, 10.0), 0.01)
        assertNull(Compass.mean(emptyList()))
        assertEquals(listOf(Direction.N, Direction.N, Direction.NE, Direction.NW), listOf(0.0, 340.0, 30.0, 320.0).map(Direction::near))
    }

    @Test fun directionNames() {
        assertEquals(Direction.N, Direction.of("북")); assertEquals(Direction.N, Direction.of("북쪽")); assertEquals(Direction.SE, Direction.of("남동 쪽"))
        assertEquals(Direction.W, Direction.of("서쪽 방향")); assertNull(Direction.of("위"))
    }

    @Test fun compassAnswers() {
        assertEquals("북쪽은 왼쪽으로 45도예요. 지금은 북동쪽을 보고 있어요.", Compass.answer(45.0, Direction.N, trueNorth = true, sure = true))
        assertEquals("남쪽은 바로 뒤예요. 지금은 북쪽을 보고 있어요.", Compass.answer(3.0, Direction.S, trueNorth = true, sure = true))
        assertEquals("동쪽은 바로 앞이에요. 지금은 동쪽을 보고 있어요. 자석이 가리키는 북쪽 기준이에요. 정확도가 낮아요. 폰을 8자로 흔들고 다시 해 보세요.",
            Compass.answer(88.0, Direction.E, trueNorth = false, sure = false))
    }

    @Test fun tiltFlatAndOnEdge() {
        assertTrue(Tilt.of(0.0, 0.05, 9.8).level)
        Tilt.of(9.8 * sin(0.1), 0.0, 9.8 * cos(0.1)).let { assertTrue(it.flat); assertEquals(5.73, it.x, 0.01); assertFalse(it.level) }
        for ((x, y) in listOf(0.0 to 9.8, 9.8 to 0.0, 0.0 to -9.8, -9.8 to 0.0)) Tilt.of(x, y, 0.0).let { assertFalse(it.flat); assertTrue(it.level, "$x $y") }
        assertEquals(5.73, Tilt.of(9.8 * sin(0.1), 9.8 * cos(0.1), 0.0).x, 0.01)
        val zero = Tilt(true, 1.0, 2.0)
        assertTrue((Tilt(true, 1.1, 2.1) - zero).level)
        assertFalse((Tilt(false, 1.0, 0.0) - zero).level, "눕힌 0점을 세웠을 때 쓰지 않는다")
    }

    @Test fun counting() {
        assertEquals(listOf(4, 1, 0, 7, 0, 3), listOf(
            Counter.next(3, CountOp.ADD, 1), Counter.next(3, CountOp.ADD, -2), Counter.next(3, CountOp.ADD, -9),
            Counter.next(3, CountOp.SET, 7), Counter.next(3, CountOp.RESET, 1), Counter.next(3, CountOp.SHOW, 1)))
        assertEquals("계수기 3이에요.", Counter.answer(3)); assertEquals("계수기 12예요.", Counter.answer(12)); assertEquals("계수기 10이에요.", Counter.answer(10))
    }

    @Test fun rulerUsesCalibration() {
        assertEquals(85.6f, Ruler(254f, 1f).mm(856f), 0.01f)
        assertEquals(80f, Ruler(254f, 1.25f).mm(1000f), 0.01f)
        assertEquals("8.6cm", Ruler.text(85.6f))
    }
}
