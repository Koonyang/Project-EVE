package dev.eve.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.wake.LiveMic
import dev.eve.assistant.wake.MicShare
import dev.eve.assistant.wake.WakeMic
import dev.eve.assistant.wake.WakeNotices
import dev.eve.assistant.wake.WakeService
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

@RunWith(RobolectricTestRunner::class)
class WakeServiceTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private var svc: ServiceController<WakeService>? = null

    @Before fun setUp() {
        FakeKeyStore.install()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        app.settings.wakeEnabled = true
    }

    @After fun tearDown() {
        MicShare.hold(MicShare.SHEET, false)
        runCatching { svc?.destroy() }
    }

    private fun status(): String? = shadowOf(app.getSystemService(NotificationManager::class.java))
        .getNotification(WakeNotices.STATUS_ID)?.extras?.getString(Notification.EXTRA_TEXT)

    private fun receivers() = shadowOf(app).registeredReceivers.count { r ->
        r.broadcastReceiver.javaClass.name.contains("WakeSignals")
    }

    @Test fun startsShowsStatusAndCleansUp() {
        val c = Robolectric.buildService(WakeService::class.java).create().startCommand(0, 1).also { svc = it }
        waitUntil("상태 알림") { status() != "준비 중" }
        assertNotNull(status())
        assertEquals(2, receivers())
        c.destroy()
        svc = null
        assertEquals(0, receivers(), "꺼질 때 화면·충전 감시를 모두 푼다")
    }

    @Test fun sleepsWithThePhone() {
        app.settings.napPhase = eve.core.power.NapPhase.WAITING
        val c = Robolectric.buildService(WakeService::class.java).create().startCommand(0, 1).also { svc = it }
        shadowOf(app.getSystemService(android.os.PowerManager::class.java)).setIsPowerSaveMode(true)
        app.sendBroadcast(Intent(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        waitUntil("잠") { app.nap.asleep.value }
        assertNotNull(c.get())
        app.settings.napPhase = eve.core.power.NapPhase.AWAKE
    }

    @Test fun survivesSignalsAndMicHolders() {
        val c = Robolectric.buildService(WakeService::class.java).create().startCommand(0, 1).also { svc = it }
        for (a in listOf(Intent.ACTION_SCREEN_OFF, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_SCREEN_ON, Intent.ACTION_POWER_DISCONNECTED)) {
            app.sendBroadcast(Intent(a))
        }
        MicShare.hold(MicShare.SHEET, true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        MicShare.hold(MicShare.SHEET, false)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertNotNull(c.get())
        assertEquals(0, MicShare.users.value)
    }

    private fun wakeMic() = WakeMic(AudioRecord(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 32_000))

    @Test fun micIsCountedAndReleasedOnce() {
        val m = wakeMic()
        assertEquals(1, MicShare.users.value)
        m.release(); m.release()
        assertEquals(0, MicShare.users.value)
    }

    /** 대화가 끝나면 다음 화면이 마이크를 쓸 수 있게 꼭 놓아야 한다. */
    @Test fun liveMicLetsGoWhenClosed() {
        val m = wakeMic().also { it.rec.startRecording() }
        val live = LiveMic(m)
        live.close()
        waitUntil("마이크 놓기") { MicShare.users.value == 0 }
        runBlocking { while (live.read() != null) Unit }
        assertTrue(live.closed)
    }
}
