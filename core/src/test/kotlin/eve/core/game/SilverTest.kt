package eve.core.game

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SilverTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2027, 1, d, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun energyGrowsOnePerSixMinutes() {
        val s = SilverState(10, at(1, 23))
        assertEquals(10, s.energyAt(at(1, 23, 5)))
        assertEquals(11, s.energyAt(at(1, 23, 6)))
        assertEquals(20, s.energyAt(at(2, 0)))
        assertEquals(at(2, 22), s.fullAt)
        assertEquals(240, s.energyAt(at(9, 0)))
        assertEquals(300, SilverState(300, at(1, 23)).energyAt(at(2, 23)))
        assertEquals(10, s.energyAt(at(1, 20))) // 시계를 되돌려도 줄지 않는다
    }

    @Test fun readsOnlyTheSure240() {
        fun e(vararg l: String) = SilverReader.energy(l.toList())
        assertEquals(96, e("Lv. 40", "96/240 +", "3/5"))
        assertEquals(0, e("0 / 240"))
        assertEquals(300, e("300/240"))
        assertEquals(96, e("96/240", "96/240"))
        assertNull(e("96/240", "12/240")) // 어느 것인지 모른다
        assertNull(e("96/200"))
        assertNull(e("1,096/240"))
        assertNull(e("96/2400"))
        assertNull(e("5/96/240"))
        assertNull(e("1234/240"))
        assertNull(e("240"))
        assertNull(e())
    }

    @Test fun sessionEndsAfterTwoLowReadings() {
        val s = SilverSession()
        assertFalse(s.saw(60)) // 한 번 더 쓸 수 있다
        assertTrue(s.saw(59)) // 159를 잘못 읽었을 수 있어 바로 다시 본다
        assertFalse(s.saw(159))
        assertTrue(s.saw(59))
        assertFalse(s.saw(null)) // 안 보이면 서두르지 않는다
        assertFalse(s.finished)
        assertFalse(s.saw(59))
        assertTrue(s.finished)
    }

    @Test fun text() {
        assertNull(SilverText.brief(null, at(2, 7), zone))
        val b = assertNotNull(SilverText.brief(SilverState(50, at(1, 23, 40)), at(2, 7, 40), zone))
        assertEquals("실버 팰리스 기력 130/240 · 18:40에 꽉 참", b.head)
        assertEquals(listOf("어제 23:40에 본 값 기준"), b.lines)
        assertEquals("기력 240/240 · 꽉 참", SilverText.status(SilverState(240, at(2, 7)), at(2, 7), zone))
        assertEquals(SilverText.NONE, SilverText.status(null, at(2, 7), zone))
    }

    @Test fun savesAndForgives() {
        assertEquals(SilverState(5, 7), SilverState.decode(SilverState(5, 7).encode()))
        listOf(null, "", "5", "a,b", "1,2,3").forEach { assertNull(SilverState.decode(it)) }
    }
}
