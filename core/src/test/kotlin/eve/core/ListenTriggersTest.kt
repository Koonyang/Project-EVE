package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ListenTriggersTest {
    private val h = 3_600_000L
    private val m = 60_000L
    private val home = "우리집"
    private fun st(now: Long, on: Boolean, ssid: String? = home, wifi: Boolean = true, drop: Long? = null,
                   charging: Boolean = false, headset: Boolean = false) =
        DeviceState(now, on, ssid, wifi, charging, headset, drop)

    @Test fun awayKeepsOldBehavior() {
        val r = ListenRules()
        assertEquals(setOf(ListenReason.AWAY), listenReasons(r, home, st(0, false, "카페"), null))
        assertTrue(listenReasons(r, home, st(0, false), null).isEmpty())
        assertTrue(listenReasons(r, home, st(0, true, "카페"), null).isEmpty())
    }

    @Test fun awayOffMeansNoAway() =
        assertTrue(listenReasons(ListenRules(away = false), home, st(0, false, "카페"), null).isEmpty())

    @Test fun sleepAtHomeListensAfterNHours() {
        val r = ListenRules(sleepHours = 6)
        val tl = ScreenTimeline(screenOn = false, now = 0)
        assertTrue(listenReasons(r, home, st(5 * h, false), tl).isEmpty())
        assertEquals(setOf(ListenReason.AFTER_SLEEP), listenReasons(r, home, st(6 * h, false), tl))
    }

    @Test fun graceAfterWakingEvenWithScreenOn() {
        val r = ListenRules(sleepHours = 6)
        val tl = ScreenTimeline(false, 0)
        tl.update(true, 7 * h)
        assertTrue(ListenReason.AFTER_SLEEP in listenReasons(r, home, st(7 * h + 10 * m, true), tl))
        // 잠깐 껐다 켜도 기상 유예는 유지
        tl.update(false, 7 * h + 12 * m)
        tl.update(true, 7 * h + 15 * m)
        assertTrue(ListenReason.AFTER_SLEEP in listenReasons(r, home, st(7 * h + 20 * m, true), tl))
        assertTrue(listenReasons(r, home, st(7 * h + 31 * m, true), tl).isEmpty())
    }

    @Test fun heavyUseIgnoresShortScreenOff() {
        val r = ListenRules(heavyUseHours = 2)
        val tl = ScreenTimeline(true, 0)
        tl.update(false, 1 * h)
        tl.update(true, 1 * h + 2 * m) // 5분 이내 → 연속 사용 유지
        assertEquals(setOf(ListenReason.HEAVY_USE), listenReasons(r, home, st(2 * h, true), tl))
        tl.update(false, 2 * h + m)
        tl.update(true, 2 * h + 20 * m) // 길게 끔 → 리셋
        assertTrue(listenReasons(r, home, st(3 * h, true), tl).isEmpty())
    }

    @Test fun dropWindow() {
        val r = ListenRules(drop = true)
        assertTrue(ListenReason.DROPPED in listenReasons(r, home, st(5 * m, true, drop = 0), null))
        assertTrue(listenReasons(r, home, st(11 * m, true, drop = 0), null).isEmpty())
    }

    @Test fun chargingAndHeadset() {
        val r = ListenRules(charging = true, headset = true)
        assertEquals(
            setOf(ListenReason.CHARGING, ListenReason.HEADSET),
            listenReasons(r, home, st(0, true, charging = true, headset = true), null),
        )
        assertTrue(listenReasons(ListenRules(), home, st(0, true, charging = true, headset = true), null).isEmpty())
    }

    @Test fun nextCheckPicksEarliest() {
        val r = ListenRules(sleepHours = 6, drop = true)
        val tl = ScreenTimeline(false, 0)
        assertEquals(10 * m, nextListenCheck(r, st(m, false, drop = 0), tl))
        assertEquals(6 * h, nextListenCheck(r, st(20 * m, false, drop = 0), tl))
    }
}

class DropDetectorTest {
    private fun feed(d: DropDetector, samples: List<Pair<Long, Float>>) = samples.any { (t, z) -> d.feed(0f, 0f, z, t) }

    @Test fun fallThenImpact() =
        assertTrue(feed(DropDetector(), listOf(0L to 9.8f, 20L to 0.5f, 80L to 0.5f, 160L to 0.5f, 200L to 40f)))

    @Test fun impactWithoutFall() = assertFalse(feed(DropDetector(), listOf(0L to 9.8f, 20L to 40f, 40L to 9.8f)))

    @Test fun tooShortFall() = assertFalse(feed(DropDetector(), listOf(0L to 0.5f, 40L to 0.5f, 60L to 40f)))

    @Test fun impactTooLate() =
        assertFalse(feed(DropDetector(), listOf(0L to 0.5f, 150L to 9.8f, 1_500L to 40f)))
}
