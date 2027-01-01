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
        val state = u.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(u)
        @Suppress("UNCHECKED_CAST")
        (state as kotlinx.coroutines.flow.MutableStateFlow<dev.eve.assistant.update.UpdateUi>).value =
            dev.eve.assistant.update.UpdateUi.Available(eve.core.update.UpdateCandidate(1, "http://localhost/a.apk"))
    }

    /** 설치까지 갔는지는 설치 허용 화면이 열리는 것으로 본다. */
    @Test
    fun `설치를 누르면 늘 자동 차단 화면부터 열고 돌아오면 이어간다`() {
        addScreen(ComponentName(rampart, "$rampart.ui.MainSettingActivity"), "$rampart.action.MAIN_SETTING_ACTIVITY")
        shadowOf(ctx).checkActivities(false)
        shadowOf(ctx.packageManager).setCanRequestPackageInstalls(false)
        val u = updater()
        u.requestInstall()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("$rampart.action.MAIN_SETTING_ACTIVITY", shadowOf(ctx).nextStartedActivity.action)
        assertNull(shadowOf(ctx).nextStartedActivity)
        u.onReturn()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(ctx).nextStartedActivity.action)
    }

    @Test
    fun `자동 차단이 없는 폰은 바로 설치한다`() {
        shadowOf(ctx).checkActivities(false)
        shadowOf(ctx.packageManager).setCanRequestPackageInstalls(false)
        updater().requestInstall()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(ctx).nextStartedActivity.action)
    }
}
