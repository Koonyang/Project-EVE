@file:Suppress("DEPRECATION")

package dev.eve.assistant

import android.content.ComponentName
import android.graphics.Rect
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.access.ScreenCover
import dev.eve.assistant.exec.Launcher
import dev.eve.assistant.exec.ScreenHandler
import dev.eve.assistant.exec.ScreenHooks
import eve.core.Action
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** 빌레 창이 덮고 있을 때 "이거 봐줘"가 뒤 화면을 읽는지. */
@RunWith(RobolectricTestRunner::class)
class LookBehindTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val controller = Robolectric.buildService(EveAccessibilityService::class.java).create()
    private val svc = controller.get()
    private val calls = mutableListOf<String>()
    private val handler = ScreenHandler(app, Launcher(app) {}, app.settings,
        ScreenHooks({ null }, {}, {}, { emptyList() }, {}, { null }, { _, _, _ -> }, { _, _, _ -> }, {}))

    @Before fun setUp() {
        app.settings.screenAwareEnabled = true
        EveAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(svc)
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(app, EveAccessibilityService::class.java).flattenToString())
    }

    @After fun tearDown() { ScreenCover.cover = null; controller.destroy() }

    private fun behind(visible: Boolean) {
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).setType(AccessibilityWindowInfo.TYPE_APPLICATION)
        fun node(t: String?) = AccessibilityNodeInfo.obtain().apply { packageName = "com.bread"; text = t; setBoundsInScreen(Rect(0, 0, 9, 9)); isVisibleToUser = true }
        shadowOf(w).setRoot(node(null).also { shadowOf(it).addChild(node("4천원 할인")) })
        shadowOf(svc).setWindows(if (visible) listOf(w) else emptyList())
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun look(): String {
        val out = GlobalScope.async(Dispatchers.Default) { handler.run(Action.LookAtScreen(null)) }
        waitUntil("읽기") { out.isCompleted }
        return out.getCompleted()
    }

    @Test fun sheetStepsAsideAndComesBack() {
        behind(false)
        ScreenCover.cover = object : ScreenCover.Cover {
            override fun hide() { assertEquals(Looper.getMainLooper(), Looper.myLooper()); calls += "치움"; behind(true) }
            override fun show() { calls += "되돌림"; behind(false) }
        }
        val out = look()
        assertTrue(out, "4천원 할인" in out)
        assertEquals(listOf("치움", "되돌림"), calls)
    }

    @Test fun saysWhyItCannotSee() {
        behind(false)
        assertTrue("찾지 못함" in look())
        app.settings.screenAwareEnabled = false
        assertTrue("화면 인식이 꺼져" in look())
        app.settings.screenAwareEnabled = true
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        assertTrue("접근성이 꺼져" in look())
    }
}
