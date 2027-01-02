package dev.eve.assistant

import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.doze.DozeWatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class DozeWatchTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val am = app.getSystemService(AudioManager::class.java)
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private var hour = 23
    private var locks = 0
    private lateinit var watch: DozeWatch
    private val volume get() = am.getStreamVolume(AudioManager.STREAM_MUSIC)

    @Before fun setUp() {
        app.settings.run { dozeEnabled = true; dozeRecord = null; dozeVolume = -1 }
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 10, 0)
        shadowOf(am).setIsMusicActive(true)
        watch = DozeWatch(svc, hour = { hour }, lock = { locks++; shadowOf(am).setIsMusicActive(false) })
    }
    @After fun tearDown() { watch.stop(); app.settings.dozeEnabled = false }

    private fun pass(sec: Long) = ShadowLooper.idleMainLooper(sec, TimeUnit.SECONDS)

    @Test fun fadesThenTurnsOffAndPutsVolumeBack() {
        pass(39 * 60)
        assertEquals(10, volume)
        pass(90)
        assertTrue(volume in 3..7, "$volume")
        assertEquals(0, locks)
        pass(60)
        assertEquals(1, locks)
        assertEquals(10, volume)
        assertEquals(-1, app.settings.dozeVolume)
        val r = assertNotNull(app.settings.dozeRecord)
        assertTrue(r.at - r.lastTouch in 40 * 60_000L..43 * 60_000L)
    }

    @Test fun changingVolumeMeansAwake() {
        pass(40 * 60 + 40)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 12, 0)
        pass(30 * 60)
        assertEquals(12, volume)
        assertEquals(0, locks)
        assertEquals(-1, app.settings.dozeVolume)
    }

    @Test fun daytimeCallsAndOffAreLeftAlone() {
        hour = 14; pass(3_600)
        hour = 23; am.mode = AudioManager.MODE_IN_COMMUNICATION; pass(3_600)
        am.mode = AudioManager.MODE_NORMAL; app.settings.dozeEnabled = false; pass(3_600)
        assertEquals(0, locks)
        assertEquals(10, volume)
        assertNull(app.settings.dozeRecord)
    }

    @Test fun stubbornAppStaysQuietUntilScreenTurnsOn() {
        watch.stop()
        watch = DozeWatch(svc, hour = { hour }, lock = { locks++ })
        pass(42 * 60)
        assertEquals(1, locks)
        assertTrue(volume <= 1, "$volume")
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)); pass(1)
        assertEquals(10, volume)
    }
}
