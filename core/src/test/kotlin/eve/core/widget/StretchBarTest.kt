package eve.core.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StretchBarTest {
    private val safe = Box(0f, 30f, 360f, 780f)
    private fun bar(col: Int, top: Float = 400f) =
        Box(20f + col * 80, top, 100f + col * 80, top + 80).let { StretchBar.of(it, safe, 1f) }

    /** 위젯 그림 속 얼굴과 자리·크기가 같아야 얼굴이 둘로 보이지 않는다. */
    @Test fun startsExactlyOverTheWidgetFace() {
        val s = bar(2).shapeAt(0f, 0f)
        assertEquals(Ball(220f, 440f, 15.9f), s.head)
        assertEquals(s.head, s.tail)
        assertEquals(Ball(220f, 440f, 28f), bar(2).shapeAt(0f, 0f, 1f).head)
    }

    /** 닫을 때는 멈칫하지 않게 0까지 이어서 작아진다. */
    @Test fun sinksAllTheWayDown() {
        val sizes = (10 downTo -10).map { bar(2).shapeAt(0f, 0f, it / 10f).head.r }
        assertTrue(sizes.zipWithNext().all { (a, b) -> b < a }, "$sizes")
        assertEquals(0f, sizes.last())
    }

    @Test fun growsTowardTheRoomierSide() {
        assertFalse(bar(0).faceOnRight)
        assertFalse(bar(1).faceOnRight)
        assertTrue(bar(2).faceOnRight)
        assertTrue(bar(3).faceOnRight)
    }

    /** 어느 칸에서 나와도 좌우 여백이 같고, 위성 자리를 덮는다. */
    @Test fun sitsInTheMiddleOfTheScreen() {
        for (col in 0..3) for (w in listOf(50f, 80f)) { // 홈 화면이 칸을 좁게 알려 줄 때도
            val x = 60f + col * 80
            val b = StretchBar.of(Box(x - w / 2, 400f, x + w / 2, 480f), safe, 1f).box
            assertEquals(b.left, 360f - b.right, 0.01f, "$col $w")
            assertTrue(b.left <= x - 28 && b.right >= x + 28, "$col $w $b")
        }
        // 넓은 화면에서는 위성을 덮는 쪽이 먼저다.
        val wide = StretchBar.of(Box(20f, 100f, 100f, 180f), Box(0f, 0f, 900f, 360f), 1f).box
        assertEquals(32f, wide.left)
    }

    @Test fun staysOnTheScreenEvenWhileBouncing() {
        for (col in 0..3) for (top in listOf(0f, 400f, 760f)) {
            val b = bar(col, top)
            assertTrue(b.box.left >= 14f && b.box.right <= 346f, "$col ${b.box}")
            assertTrue(b.box.top >= 30f && b.box.bottom <= 780f, "$top ${b.box}")
            val s = b.shapeAt(1.15f, 0f)
            assertTrue(s.tail.x - s.tail.r >= 0f && s.tail.x + s.tail.r <= 360f, "$col $s")
        }
    }

    @Test fun waistThinsOnlyWhileMoving() {
        val b = bar(0)
        assertEquals(b.shapeAt(1f, 0f).head.r, b.shapeAt(1f, 0f).neck)
        val fast = b.shapeAt(0.5f, 8f)
        assertTrue(fast.neck < fast.tail.r && fast.tail.r < fast.head.r && fast.neck > 0f)
    }

    /** 누른 뒤로 몸은 커지기만 한다. */
    @Test fun neverShrinksWhileOpening() {
        val b = bar(1)
        var width = 0f
        for (i in 0..30) {
            val s = b.shapeAt(i / 30f, 8f, (i / 10f).coerceAtMost(1f))
            val now = maxOf(s.head.x + s.head.r, s.tail.x + s.tail.r) - minOf(s.head.x - s.head.r, s.tail.x - s.tail.r)
            assertTrue(now >= width, "$i")
            width = now
        }
    }

    @Test fun screenStartsAsTheVisorAndFillsTheBar() {
        for (col in listOf(0, 3)) {
            val b = bar(col)
            val face = b.shapeAt(0f, 0f)
            val u = face.head.r / 70
            val v = b.screenAt(face, 0f, 0f, true, 0f)
            assertEquals(-9f, v.tilt)
            assertEquals(102 * u, v.box.width, 0.01f)
            assertEquals(54 * u, v.box.height, 0.01f)
            assertEquals(face.head.x + 7 * u, v.box.centerX, 0.01f)
            val full = b.screenAt(b.shapeAt(1f, 0f), 1f, 100f, true, 0f)
            assertEquals(0f, full.tilt, 0.01f)
            assertEquals(b.box.left + 11 * b.box.height / 140, full.box.left, 0.01f)
            assertEquals(b.box.width - full.box.width, b.box.height + 100 - full.box.height, 0.01f)
        }
    }

    /** 빠르게 늘어나 허리가 잘록해도 화면이 몸 밖으로 나가지 않고, 격자가 뒤집히지 않는다. */
    @Test fun screenStaysInsideTheBody() {
        val m = FloatArray(FaceScreen.POINTS)
        fun at(row: Int, col: Int) = ((row * (FaceScreen.COLS + 1) + col) * 2).let { m[it] to m[it + 1] }
        for (col in listOf(0, 3)) for (p in listOf(0f, 0.1f, 0.3f, 0.6f, 1f)) for (more in listOf(0f, 120f)) {
            val b = bar(col)
            val s = b.shapeAt(p, 9f)
            b.screenAt(s, p, more, true, 8f.takeIf { more > 0 } ?: 0f).mesh(m)
            val mid = (s.head.x + s.tail.x) / 2
            for (c in 4..FaceScreen.COLS - 4) {
                val (x, y) = at(4, c)
                if (p == 1f && kotlin.math.abs(x - mid) < 5) assertTrue(y > s.head.y - s.neck, "$p $c")
                assertTrue(y > s.head.y - s.head.r, "$p $c")
                assertTrue(at(10, c + 1).first > at(10, c).first, "$p $c")
                assertTrue(at(14, c).second > at(12, c).second, "$p $c")
            }
        }
    }

    @Test fun narrowScreenDoesNotBreak() {
        val b = StretchBar.of(Box(0f, 0f, 60f, 60f), Box(0f, 0f, 200f, 300f), 1f)
        assertEquals(172f, b.box.width)
    }

    @Test fun opensUpOnlyWhenThereIsNoRoomBelow() {
        assertTrue(bar(0, 400f).opensDown(safe, 240f))
        val low = bar(0, 700f)
        assertFalse(low.opensDown(safe, 240f))
        assertTrue(low.room(safe, false, 1f) > 240f)
        assertEquals(0f, StretchBar.waist(200f, 0f, 1f))
        assertEquals(StretchBar.waist(200f, 900f, 1f), StretchBar.waist(200f, -900f, 1f))
        assertTrue(StretchBar.waist(10f, 9_000f, 1f) <= 2f)
    }

    @Test fun longerRepliesStayLonger() {
        assertTrue(StretchBar.holdMs("네") < StretchBar.holdMs("내일 오전 7시에 알람을 맞췄어요."))
        assertEquals(12_000L, StretchBar.holdMs("가".repeat(500)))
    }
}
