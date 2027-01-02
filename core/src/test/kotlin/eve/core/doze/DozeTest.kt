package eve.core.doze

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class DozeTest {
    private val min = 60_000L

    /** [from]분부터 [to]분까지 30초마다 보고, 일어난 일만 모은다. */
    private fun Doze.watch(from: Int, to: Int, watching: Boolean = true) =
        (from * 2..to * 2).mapNotNull { h -> tick(h * 30_000L, watching).takeIf { it != DozeMove.NONE }?.let { it to h / 2 } }

    @Test fun fortyStillMinutesFadeThenStop() {
        assertEquals(listOf(DozeMove.FADE to 45, DozeMove.STOP to 46), Doze().watch(5, 50))
    }

    @Test fun touchStartsOver() {
        val d = Doze()
        d.watch(0, 39)
        assertEquals(DozeMove.NONE, d.touched(39 * min))
        assertEquals(listOf(DozeMove.FADE to 79), d.watch(40, 79))
        assertEquals(DozeMove.BACK, d.touched(79 * min + 40_000))
        assertEquals(emptyList(), d.watch(80, 119))
        assertEquals(DozeMove.FADE, d.tick(120 * min, true))
    }

    @Test fun shortGapBetweenVideosKeepsCounting() {
        val d = Doze()
        d.watch(0, 20); d.watch(20, 21, watching = false)
        assertEquals(listOf(DozeMove.FADE to 40, DozeMove.STOP to 41), d.watch(22, 41))
        val e = Doze()
        e.watch(0, 20); e.watch(20, 25, watching = false)
        assertEquals(emptyList(), e.watch(26, 65))
    }

    @Test fun userStoppingDuringFadePutsVolumeBack() {
        val d = Doze()
        d.watch(0, 40)
        assertEquals(DozeMove.BACK, d.tick(40 * min + 5_000, false))
    }

    @Test fun nightAndVolume() {
        assertEquals(listOf(22, 23, 0, 6), listOf(7, 12, 21, 22, 23, 0, 6).filter(Doze::night))
        assertEquals(listOf(10, 5, 0), listOf(0L, 30_000L, 70_000L).map { Doze.volume(10, it) })
    }

    @Test fun tiltIsMovingButBuzzIsNot() {
        val m = StillMeter()
        var t = 0L
        fun feed(sec: Int, x: Float, buzz: Float = 0f) = (0 until sec * 50).map { i -> t += 20; m.add(t, x + if (i % 2 == 0) buzz else -buzz, 0f, 9.8f) }.any { it }
        assertFalse(feed(10, 0f)); assertFalse(feed(3, 0f, buzz = 3f)); assertTrue(feed(3, 1.5f)); assertFalse(feed(10, 1.5f))
    }

    @Test fun answerTellsBothPlaces() {
        val zone = ZoneId.of("Asia/Seoul")
        fun at(h: Int, m: Int) = LocalDateTime.of(2027, 1, 3, h, m).atZone(zone).toInstant().toEpochMilli()
        val r = DozeRecord(at(1, 21), at(0, 40), Watched("유튜브", "다큐 2부", 3_725_000), Watched("유튜브", "다큐 1부", 65_000))
        assertEquals("1/3 1:21에 껐어요. 앱 유튜브, 멈춘 곳 '다큐 2부' 1:02:05.\n마지막으로 만진 때 0:40, 보던 것 '다큐 1부' 1:05. 잠든 건 그 뒤예요.", DozeText.answer(DozeRecord.decode(r.encode()), zone))
        assertTrue("알림 접근" in DozeText.answer(DozeRecord(at(1, 21), at(0, 40), Watched("유튜브")), zone))
        assertEquals(DozeText.NONE, DozeText.answer(null, zone))
        assertNull(DozeRecord.decode("깨짐"))
    }
}
