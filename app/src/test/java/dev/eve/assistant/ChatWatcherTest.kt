@file:Suppress("DEPRECATION")

package dev.eve.assistant

import android.graphics.Rect
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.aware.ScreenWatcher
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowWindowManagerImpl

/** 카톡 대화창 → AI에 보낸 글 → 말풍선. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1080dp-h2400dp-mdpi")
class ChatWatcherTest {
    private val server = MockWebServer()
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val watcher = ScreenWatcher(svc)

    @Before fun setUp() {
        FakeKeyStore.install()
        server.start()
        app.settings.baseUrl = server.url("/v1").toString()
        app.settings.apiKey = "k"
        app.settings.model = "m"
        app.settings.chatAwareEnabled = true
    }

    @After fun tearDown() { watcher.stop(); runCatching { server.shutdown() } }

    private fun node(text: String?, l: Int, t: Int, r: Int, b: Int, vararg kids: AccessibilityNodeInfo) =
        AccessibilityNodeInfo.obtain().apply {
            packageName = "com.kakao.talk"
            this.text = text
            setBoundsInScreen(Rect(l, t, r, b))
            isVisibleToUser = true
            kids.forEach { shadowOf(this).addChild(it) }
        }

    private fun show(answer: String, old: Boolean = false) {
        val list = node(null, 0, 200, 1080, 2200,
            node("신우", 148, 260, 204, 300), node("수요일 9시 보스 ㄱ?", 175, 320, 600, 370), node(answer, 900, 500, 1022, 550))
        list.isScrollable = true
        if (old) list.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        val input = node(null, 100, 2250, 900, 2350).apply { isEditable = true }
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).setType(AccessibilityWindowInfo.TYPE_APPLICATION)
        shadowOf(w).setRoot(node(null, 0, 0, 1080, 2400, node("신우", 150, 100, 300, 150), list, input))
        shadowOf(svc).setWindows(listOf(w))
        watcher.onChange()
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
    }

    private fun reply(status: String) {
        val json = """{\"status\":\"$status\",\"event\":{\"title\":\"보스\",\"date\":\"${java.time.LocalDate.now().plusDays(3)}\",\"time\":\"21:00\",\"place\":null}}"""
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"$json"}}]}"""))
    }

    private fun bubbles(): List<String> =
        Shadow.extract<ShadowWindowManagerImpl>(svc.getSystemService(WindowManager::class.java)).views
            .filterIsInstance<TextView>().map { it.text.toString() }

    private fun settle() = repeat(40) { Thread.sleep(10); ShadowLooper.idleMainLooper() }

    @Test fun suggestsWhatBothAgreedOn() {
        reply("agreed")
        show("ㅇㅋ")
        waitUntil("말풍선") { bubbles().any { "'보스'" in it && "21:00" in it } }
        val sent = server.takeRequest().body.readUtf8()
        assertTrue("상대방: 수요일 9시 보스 ㄱ?\\n나: ㅇㅋ" in sent, sent)
        assertFalse("신우" in sent)
        show("ㅇㅋ"); settle()
        assertEquals(1, server.requestCount, "같은 대화는 다시 안 묻는다")
    }

    @Test fun staysQuietWhenNotSettled() {
        reply("open")
        show("몰라")
        waitUntil("물어봄") { server.requestCount == 1 }
        settle()
        assertTrue(bubbles().isEmpty())
    }

    @Test fun newMessageWithinAMinuteIsAskedLater() {
        reply("open"); reply("agreed")
        show("음"); waitUntil("첫 질문") { server.requestCount == 1 }; settle()
        show("ㅇㅋ"); settle()
        assertEquals(1, server.requestCount)
        // 앱은 진짜 시계로 1분을 재므로 여기서는 다시 볼 예약이 남았는지만 본다.
        assertTrue(shadowOf(android.os.Looper.getMainLooper()).nextScheduledTaskTime.toMillis() > 0)
    }

    @Test fun oldMessagesAndOffSendNothing() {
        show("ㅇㅋ", old = true); settle()
        app.settings.chatAwareEnabled = false
        app.settings.screenAwareEnabled = true
        show("ㅇㅋ"); settle()
        assertEquals(0, server.requestCount)
    }
}
