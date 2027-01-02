package dev.eve.assistant

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.power.BatteryNap
import dev.eve.assistant.power.NapActivity
import eve.core.power.NapPhase
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class BatteryNapTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val power get() = shadowOf(app.getSystemService(PowerManager::class.java))

    @Before fun setUp() { FakeKeyStore.install() }

    private fun battery(percent: Int, plugged: Int = 0) {
        app.sendBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, percent)
            .putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_PLUGGED, plugged))
        ShadowLooper.idleMainLooper()
    }
    private fun saver(on: Boolean) {
        power.setIsPowerSaveMode(on)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        ShadowLooper.idleMainLooper()
    }
    private fun notice() = nm.activeNotifications.firstOrNull { it.id == BatteryNap.ID }?.notification
    private fun press(label: String) { notice()!!.actions.first { it.title == label }.actionIntent.send(); ShadowLooper.idleMainLooper() }
    private fun lowPower() = Settings.Global.getInt(app.contentResolver, BatteryNap.LOW_POWER, 0)

    @Test fun approvalTurnsSavingOnThenSleepsUntilCharging() {
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        battery(16); assertNull(notice())
        battery(15); assertEquals("배터리 15% 남았어요", notice()!!.extras.getString("android.title"))
        press("네")
        assertEquals(1, lowPower())
        assertFalse(app.nap.asleep.value, "절전이 켜지기 전에는 안 잔다")
        saver(true)
        assertTrue(app.nap.asleep.value)
        assertNull(notice())
        battery(15, BatteryManager.BATTERY_PLUGGED_AC)
        assertFalse(app.nap.asleep.value)
    }

    @Test fun refusalIsKeptUntilCharging() {
        battery(12); press("아니요")
        assertNull(notice())
        battery(9); assertNull(notice())
        assertEquals(0, lowPower())
        battery(9, BatteryManager.BATTERY_PLUGGED_USB); battery(14)
        assertTrue(notice() != null)
    }

    @Test fun saysSoWhenSavingDoesNotTurnOn() {
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        battery(10); press("네")
        ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals("절전 모드를 켜지 못했어요", notice()!!.extras.getString("android.title"))
        assertFalse(app.nap.asleep.value)
    }

    @Test fun withoutPermissionOpensSettingsAndSleepsWhenTurnedOn() {
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        battery(10)
        val a = Robolectric.buildActivity(NapActivity::class.java).create().get()
        assertEquals(Settings.ACTION_BATTERY_SAVER_SETTINGS, shadowOf(a).nextStartedActivity.action)
        assertEquals(NapPhase.WAITING, app.settings.napPhase)
        saver(true)
        assertTrue(app.nap.asleep.value)
        saver(false)
        assertFalse(app.nap.asleep.value)
    }
}
