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
        assertEquals(10, s.amountAt(at(1, 23, 5)))
        assertEquals(11, s.amountAt(at(1, 23, 6)))
        assertEquals(20, s.amountAt(at(2, 0)))
        assertEquals(at(2, 22), s.fullAt)
        assertEquals(240, s.amountAt(at(9, 0)))
        assertEquals(300, SilverState(300, at(1, 23)).amountAt(at(2, 23)))
        assertEquals(10, s.amountAt(at(1, 20))) // 시계를 되돌려도 줄지 않는다
    }

    @Test fun readsOnlyTheSure240() {
        fun e(vararg l: String) = SilverReader.read(l.toList())[SilverGauge.ENERGY]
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

    @Test fun freeTimeIsReadApartAndGrowsSlower() {
        assertEquals(mapOf(SilverGauge.ENERGY to 96, SilverGauge.FREE to 150), SilverReader.read(listOf("96/240", "150 / 300")))
        assertEquals(mapOf(SilverGauge.FREE to 240), SilverReader.read(listOf("240/300", "3/5")))
        assertEquals(mapOf(SilverGauge.ENERGY to 96), SilverReader.read(listOf("96/240", "150/300", "20/300")))
        val s = SilverState(0, at(1, 0), SilverGauge.FREE)
        assertEquals(0, s.amountAt(at(1, 0, 23)))
        assertEquals(1, s.amountAt(at(1, 0, 24)))
        assertEquals(at(6, 0), s.fullAt)
    }

    @Test fun sessionEndsWhenBothAreLowTwice() {
        val s = SilverSession()
        fun energy(n: Int) = s.saw(mapOf(SilverGauge.ENERGY to n))
        fun free(n: Int) = s.saw(mapOf(SilverGauge.FREE to n))
        assertFalse(energy(21))
        assertTrue(energy(20)) // 120을 잘못 읽었을 수 있어 바로 다시 본다
        assertFalse(energy(120))
        assertTrue(energy(20))
        assertFalse(s.saw(emptyMap())) // 안 보이면 서두르지 않는다
        assertFalse(energy(20))
        assertFalse(s.finished, "자유 일정표가 남았다")
        assertTrue(free(3)); assertFalse(s.finished)
        assertFalse(free(3)); assertTrue(s.finished)
        energy(80)
        assertFalse(s.finished, "아이템으로 채우면 다시 본다")
    }

    @Test fun text() {
        fun free(n: Int, at: Long) = SilverState(n, at, SilverGauge.FREE)
        val now = at(2, 7, 40); val night = at(1, 23, 40)
        assertNull(SilverText.brief(emptyList(), now, zone))
        val one = assertNotNull(SilverText.brief(listOf(SilverState(50, night)), now, zone))
        assertEquals("실버 팰리스 기력 130/240 · 18:40에 꽉 참", one.head)
        assertEquals(listOf("어제 23:40에 본 값 기준"), one.lines)
        val both = assertNotNull(SilverText.brief(listOf(SilverState(50, night), free(280, night)), now, zone))
        assertEquals(one.head, both.head)
        assertEquals(listOf("자유 일정표 300/300 · 꽉 참", "어제 23:40에 본 값 기준"), both.lines)
        assertEquals(1f, both.filled)
        assertEquals("기력 240/240 · 꽉 참\n자유 일정표 300/300 · 꽉 참\n자유 일정표: 어제 23:40에 본 값 기준",
            SilverText.status(listOf(SilverState(240, now), free(300, night)), now, zone))
        assertEquals(SilverText.NONE, SilverText.status(emptyList(), now, zone))
    }

    @Test fun savesAndForgives() {
        assertEquals(SilverState(5, 7), SilverState.decode(SilverState(5, 7).encode()))
        listOf(null, "", "5", "a,b", "1,2,3").forEach { assertNull(SilverState.decode(it)) }
    }
}
