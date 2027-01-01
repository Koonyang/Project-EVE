package dev.eve.assistant

import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.update.AutoBlocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class AutoBlockerTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private val rampart = "com.samsung.android.rampart"

    @Before
    fun checkActivities() = shadowOf(ctx).checkActivities(true)

    private fun addScreen(c: ComponentName, action: String) = shadowOf(ctx.packageManager).run {
        addActivityIfNotPresent(c)
        addIntentFilterForActivity(c, IntentFilter(action).apply { addCategory("android.intent.category.DEFAULT") })
    }

    @Test
    fun `켜짐 여부를 읽고 없으면 모른다고 한다`() {
        assertNull(AutoBlocker.isOn(ctx))
        Settings.Secure.putString(ctx.contentResolver, "rampart_main_switch_enabled", "1")
        assertEquals(true, AutoBlocker.isOn(ctx))
        Settings.Secure.putString(ctx.contentResolver, "rampart_main_switch_enabled", "0")
        assertEquals(false, AutoBlocker.isOn(ctx))
    }

    @Test
    fun `자동 차단 화면을 바로 연다`() {
        addScreen(ComponentName(rampart, "$rampart.ui.MainSettingActivity"), "$rampart.action.MAIN_SETTING_ACTIVITY")
        assertTrue(AutoBlocker.open(ctx))
        assertEquals("$rampart.action.MAIN_SETTING_ACTIVITY", shadowOf(ctx).nextStartedActivity.action)
    }

    @Test
    fun `그 화면이 없으면 보안 설정을 연다`() {
        addScreen(ComponentName("com.android.settings", "com.android.settings.Security"), Settings.ACTION_SECURITY_SETTINGS)
        assertTrue(AutoBlocker.open(ctx))
        assertEquals(Settings.ACTION_SECURITY_SETTINGS, shadowOf(ctx).nextStartedActivity.action)
    }

    private fun updater() = dev.eve.assistant.update.AppUpdater(ctx, dev.eve.assistant.data.SecureSettings(ctx)).also { u ->
        addScreen(ComponentName(rampart, "$rampart.ui.MainSettingActivity"), "$rampart.action.MAIN_SETTING_ACTIVITY")
        val state = u.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(u)
        @Suppress("UNCHECKED_CAST")
        (state as kotlinx.coroutines.flow.MutableStateFlow<dev.eve.assistant.update.UpdateUi>).value =
            dev.eve.assistant.update.UpdateUi.Available(eve.core.update.UpdateCandidate(1, "http://localhost/a.apk"))
    }

    private fun stopped(u: dev.eve.assistant.update.AppUpdater) = (u.state.value as dev.eve.assistant.update.UpdateUi.Available).stopped

    @Test
    fun `켜졌는지 모른 채 설치 허용이 꺼져 있으면 자동 차단부터 연다`() {
        shadowOf(ctx.packageManager).setCanRequestPackageInstalls(false)
        updater().requestInstall()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("$rampart.action.MAIN_SETTING_ACTIVITY", shadowOf(ctx).nextStartedActivity.action)
    }

    @Test
    fun `설치 창이 그냥 닫히면 끄러 가는 길을 보여 준다`() {
        val u = updater()
        u.onAborted()
        assertTrue(stopped(u))
        assertNull(shadowOf(ctx).nextStartedActivity)
        u.goToBlocker()
        assertEquals("$rampart.action.MAIN_SETTING_ACTIVITY", shadowOf(ctx).nextStartedActivity.action)
    }

    @Test
    fun `꺼진 걸 알면 취소는 취소로 본다`() {
        Settings.Secure.putString(ctx.contentResolver, "rampart_main_switch_enabled", "0")
        val u = updater()
        u.onAborted()
        assertEquals(false, stopped(u))
    }
}
