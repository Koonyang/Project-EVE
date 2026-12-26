@file:Suppress("DEPRECATION")

package dev.eve.assistant

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.aware.AdSkipper
import eve.core.aware.AdSkip
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class AdSkipperTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val skipper = AdSkipper(svc, ::search)

    private fun search(n: AccessibilityNodeInfo, q: String): List<AccessibilityNodeInfo> =
        listOf(n).filter { it.text?.contains(q, ignoreCase = true) == true } + (0 until n.childCount).flatMap { search(n.getChild(it), q) }
    private val button = AtomicInteger()
    private val ad = AtomicInteger()

    @Before fun setUp() { app.settings.adSkipEnabled = true }
    @After fun tearDown() { skipper.stop() }

    private fun node(l: Int, t: Int, r: Int, b: Int, text: String? = null, clicks: AtomicInteger? = null) =
        AccessibilityNodeInfo.obtain().apply {
            packageName = AdSkip.PKG
            this.text = text
            setBoundsInScreen(Rect(l, t, r, b))
            isVisibleToUser = true
            isClickable = clicks != null
            clicks?.let { c -> shadowOf(this).setOnPerformActionListener { _, _ -> c.incrementAndGet(); true } }
        }

    /** 광고 영역(누르면 광고주) 안에 [label] 글자. [inButton]이면 버튼으로 감싼다. */
    private fun show(label: String, inButton: Boolean) {
        val root = node(0, 0, 1080, 2000)
        val area = node(0, 0, 1080, 600, clicks = ad)
        val text = node(800, 500, 950, 540, label)
        shadowOf(root).addChild(area)
        if (inButton) {
            val b = node(770, 480, 1040, 560, clicks = button)
            shadowOf(area).addChild(b)
            shadowOf(b).addChild(text)
        } else shadowOf(area).addChild(text)
        seal(root)
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).setType(AccessibilityWindowInfo.TYPE_APPLICATION)
        shadowOf(w).setRoot(root)
        shadowOf(svc).setWindows(listOf(w))
    }

    /** 시스템이 주는 노드처럼 읽기 전용으로. 아니면 검색을 부를 때 예외가 난다. */
    private fun seal(n: AccessibilityNodeInfo) {
        AccessibilityNodeInfo::class.java.getMethod("setSealed", Boolean::class.javaPrimitiveType).invoke(n, true)
        for (i in 0 until n.childCount) seal(n.getChild(i))
    }

    private fun settle() = repeat(20) { Thread.sleep(10); ShadowLooper.idleMainLooper() }

    @Test fun pressesTheButtonNotTheAd() {
        show("광고 건너뛰기", inButton = true)
        skipper.onChange(AdSkip.PKG)
        waitUntil("건너뛰기 누름") { button.get() > 0 }
        assertEquals(0, ad.get())
    }

    @Test fun touchesTheLabelWhenThereIsNoButton() {
        show("광고 건너뛰기", inButton = false)
        skipper.onChange(AdSkip.PKG)
        waitUntil("실제 터치") { shadowOf(svc).gesturesDispatched.isNotEmpty() }
        assertEquals(0, ad.get())
    }

    @Test fun leavesTitlesOtherAppsAndOffAlone() {
        show("유튜브 광고 건너뛰기 꿀팁", inButton = true)
        skipper.onChange(AdSkip.PKG); settle()
        show("광고 건너뛰기", inButton = true)
        skipper.onChange("com.android.chrome"); settle()
        app.settings.adSkipEnabled = false
        skipper.onChange(AdSkip.PKG); settle()
        assertEquals(0, button.get() + ad.get() + shadowOf(svc).gesturesDispatched.size)
    }
}
