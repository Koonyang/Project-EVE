@file:Suppress("DEPRECATION")

package dev.eve.assistant

import android.app.NotificationManager
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Rect
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.aware.PerkNotices
import dev.eve.assistant.aware.ScreenWatcher
import dev.eve.assistant.backup.PhoneData
import dev.eve.assistant.data.PerkStore
import eve.core.Action
import eve.core.perk.PerkBook
import eve.core.perk.PerkKind
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowWindowManagerImpl

/** 저장한 혜택이 주문 화면 말풍선과 알림으로 이어지는지. */
@RunWith(RobolectricTestRunner::class)
class PerkFlowTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val watcher = ScreenWatcher(svc)
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val file = File(app.filesDir, "perks.enc")
    private val order = listOf("결제수단", "12월 30일 오후 3시 도착 예정", "12,300원 결제하기")

    @Before fun setUp() {
        FakeKeyStore.install()
        server.start()
        app.perks.replace(PerkBook())
        app.settings.perkAwareEnabled = true
        app.settings.run { baseUrl = server.url("/v1").toString(); apiKey = "k"; model = "m"; screenAwareEnabled = true }
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = SHOP
            applicationInfo = ApplicationInfo().apply { packageName = SHOP; nonLocalizedLabel = "배달의민족" }
        })
    }

    @After fun tearDown() { watcher.stop(); server.shutdown() }

    private fun save(name: String, place: String, until: LocalDate? = null) =
        app.perks.run(Action.SavePerk(PerkKind.COUPON, name, "3천 원 할인", listOf(place), until?.toString()))

    private fun show(pkg: String, texts: List<String>) {
        fun node(t: String?) = AccessibilityNodeInfo.obtain().apply { packageName = pkg; text = t; setBoundsInScreen(Rect(0, 0, 100, 100)); isVisibleToUser = true }
        val root = node(null).also { r -> texts.forEach { shadowOf(r).addChild(node(it)) } }
        val w = AccessibilityWindowInfo.obtain()
        shadowOf(w).setType(AccessibilityWindowInfo.TYPE_APPLICATION)
        shadowOf(w).setRoot(root)
        shadowOf(svc).setWindows(listOf(w))
        watcher.onChange()
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
    }

    private fun bubbles() = Shadow.extract<ShadowWindowManagerImpl>(svc.getSystemService(WindowManager::class.java)).views
        .filterIsInstance<TextView>().map { it.text.toString() }

    private fun settle() = repeat(40) { Thread.sleep(10); ShadowLooper.idleMainLooper() }

    @Test fun orderScreenShowsPerksAndStaysOnThePhone() {
        save("배민 쿠폰", "배달의민족"); save("요기요 쿠폰", "요기요")
        show(SHOP, order)
        waitUntil("말풍선") { bubbles().isNotEmpty() }
        assertEquals(listOf("여기서 쓸 수 있어요\n· 배민 쿠폰: 3천 원 할인 (배달의민족)"), bubbles())
        ShadowLooper.idleMainLooper(20, TimeUnit.SECONDS)
        assertTrue(bubbles().isEmpty())
        show(SHOP, order); settle()
        assertTrue("같은 내용은 되풀이하지 않는다", bubbles().isEmpty())
        assertEquals("화면 인식이 켜져 있어도 주문 화면은 AI로 안 간다", 0, server.requestCount)
    }

    @Test fun staysQuietWhereItShould() {
        save("배민 쿠폰", "배달의민족")
        show(SHOP, listOf("메뉴", "9,900원")); settle()
        show("com.kakaopay.app", order); settle()
        app.settings.perkAwareEnabled = false
        show(SHOP, order); settle()
        assertTrue(bubbles().isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test fun endingSoonIsToldOnceAndHiddenOnTheLockScreen() {
        val last = LocalDate.now().plusDays(10)
        save("배민 쿠폰", "배달의민족", last)
        PerkNotices.tellEnding(app)
        assertTrue(nm.activeNotifications.isEmpty())
        val soon = last.minusDays(3).atTime(10, 1)
        PerkNotices.tellEnding(app, soon)
        val n = nm.activeNotifications.single().notification
        assertTrue(n.extras.getCharSequence("android.text")!!.contains("배민 쿠폰"))
        assertFalse(n.publicVersion.extras.toString().contains("배민"))
        nm.cancelAll()
        PerkNotices.tellEnding(app, soon.plusHours(1))
        assertTrue(nm.activeNotifications.isEmpty())
    }

    @Test fun paymentTellsWhatWasMissed() {
        app.lifeLog.replace(eve.core.life.LifeBook())
        app.payLog.enabled = true
        app.settings.payLogSenders = setOf("15880000")
        save("상회 쿠폰", "한빛상회")
        val at = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        app.payLog.receive("15880000", "NH카드1*2*승인\n홍*동\n12,300원 (일시불)\n$at\n한빛상회", System.currentTimeMillis() + 1)
        val n = nm.activeNotifications.single { it.id == PerkNotices.MISSED }.notification
        assertEquals("한빛상회에서 쓸 혜택이 있었어요", n.extras.getCharSequence("android.title").toString())
        assertEquals(1, app.lifeLog.book.value!!.entries.size)
    }

    @Test fun fileSurvivesRestartAndBrokenOneIsNotOverwritten() {
        save("배민 쿠폰", "배달의민족")
        assertFalse(file.readText().contains("배민"))
        assertEquals(app.perks.book.value, PerkStore(app, app.settings).book.value)
        val phone = PhoneData(app)
        val saved = phone.read()
        app.perks.replace(PerkBook())
        phone.write(saved.copy(perks = null), emptySet())
        assertEquals(0, app.perks.book.value!!.perks.size)
        phone.write(saved, emptySet())
        assertEquals(1, app.perks.book.value!!.perks.size)

        file.writeText("깨짐")
        val broken = PerkStore(app, app.settings)
        assertNull(broken.book.value)
        assertThrows(IOException::class.java) { broken.run(Action.FindPerk(null)) }
        assertEquals("깨짐", file.readText())
    }

    private companion object { const val SHOP = "com.shop.test" }
}
