package eve.core.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StretchBarTest {
    private val safe = Box(0f, 30f, 360f, 780f)
    private fun bar(col: Int, top: Float = 400f, r: Float = 28f) =
        Box(20f + col * 80, top, 100f + col * 80, top + 80).let { StretchBar.of(it, Ball(it.centerX, top + 45, r), safe, 1f) }

    @Test fun startsExactlyOnTheWidget() {
        val s = bar(2).shapeAt(0f, 0f)
        assertEquals(Ball(220f, 445f, 28f), s.head)
        assertEquals(s.head, s.tail)
    }

    @Test fun growsTowardTheRoomierSide() {
        assertFalse(bar(0).faceOnRight)
        assertFalse(bar(1).faceOnRight)
        assertTrue(bar(2).faceOnRight)
        assertTrue(bar(3).faceOnRight)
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

    @Test fun smallFaceStillGetsReadableBar() = assertEquals(56f, bar(0, r = 18f).box.height)

    @Test fun narrowScreenDoesNotBreak() {
        val b = StretchBar.of(Box(0f, 0f, 60f, 60f), Ball(30f, 33f, 20f), Box(0f, 0f, 200f, 300f), 1f)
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
