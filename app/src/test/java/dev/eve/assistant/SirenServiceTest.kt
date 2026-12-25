package dev.eve.assistant

import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.call.SirenService
import dev.eve.assistant.call.SirenSound
import eve.core.call.Siren
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class SirenServiceTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val am = app.getSystemService(AudioManager::class.java)
    private val nm = app.getSystemService(NotificationManager::class.java)
    private var svc: ServiceController<SirenService>? = null

    private var volume: Int
        get() = am.getStreamVolume(AudioManager.STREAM_ALARM)
        set(v) = am.setStreamVolume(AudioManager.STREAM_ALARM, v, 0)
    private val max get() = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)

    @Before fun setUp() { volume = 2 }
    @After fun tearDown() { end() }

    private fun ring() = Robolectric.buildService(SirenService::class.java,
        Intent(app, SirenService::class.java).putExtra("caller", "엄마")).create().startCommand(0, 1).also { svc = it }
    private fun end() { svc?.destroy(); svc = null }

    @Test fun ringsAtMaxAndPutsVolumeBack() {
        ring()
        assertTrue(SirenService.ringing.value)
        assertEquals(max, volume)
        end()
        assertFalse(SirenService.ringing.value)
        assertEquals(2, volume)
    }

    @Test fun secondStartKeepsOriginalVolume() {
        ring().startCommand(0, 2)
        end()
        assertEquals(2, volume)
    }

    @Test fun stopsByItself() {
        val s = ring().get()
        ShadowLooper.idleMainLooper(Siren.MAX_MS - 1000, TimeUnit.MILLISECONDS)
        assertFalse(shadowOf(s).isStoppedBySelf)
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        assertTrue(shadowOf(s).isStoppedBySelf)
    }

    @Test fun staysQuietDuringACall() {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        val s = ring().get()
        assertTrue(shadowOf(s).isStoppedBySelf)
        assertFalse(SirenService.ringing.value)
        assertEquals(2, volume)
    }

    @Test fun lockscreenHidesTheName() {
        ring()
        val n = shadowOf(nm).allNotifications.single()
        assertTrue("엄마" in n.extras.getString("android.title")!!)
        assertFalse("엄마" in n.publicVersion.extras.getString("android.title")!!)
        assertEquals("끄기", n.publicVersion.actions.single().title)
    }

    @Test fun volumeComesBackAfterTheAppDied() {
        SirenSound.raise(app)
        assertEquals(max, volume)
        SirenSound.restore(app)
        assertEquals(2, volume)
        volume = 5
        SirenSound.restore(app) // 되돌린 뒤에는 건드리지 않는다
        assertEquals(5, volume)
    }

    @Test fun liftsAndRestoresDnd() {
        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        ring()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
        end()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_NONE, nm.currentInterruptionFilter)
    }
}
