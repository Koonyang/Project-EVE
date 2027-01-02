package dev.eve.assistant

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.brief.MorningBrief
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import eve.core.brief.BriefPart
import eve.core.brief.BriefText
import eve.core.brief.Weather
import eve.core.perk.Perk
import eve.core.perk.PerkAlerts
import eve.core.perk.PerkBook
import eve.core.perk.PerkKind
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/** 아침에 처음 잠금을 풀면 브리핑 카드가 한 번만 뜨는지. */
@RunWith(RobolectricTestRunner::class)
class MorningBriefTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private val today = java.time.LocalDate.now()
    private var now: LocalDateTime = today.atTime(7, 30)
    private var weather: suspend (LocalDateTime) -> Weather? = { Weather(3, 9, "오후에 비", true) }
    private var asked = 0
    private val brief = MorningBrief(app, { now }, { asked++; weather(it) })

    @Before fun setUp() {
        FakeKeyStore.install()
        VilleCards.attach(svc)
        app.perks.replace(PerkBook())
        app.settings.run { briefEnabled = true; briefShown = null; briefParts = BriefPart.entries.toSet() }
        brief.attach(svc)
    }

    @After fun tearDown() { brief.detach(svc); VilleCards.detach(svc) }

    private fun unlock() {
        keyguard.setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
    }
    private fun card() = cardTexts(svc)
    private fun press(label: String) { ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS); cardViews(svc).single { it.text.toString() == label }.performClick() }

    @Test fun firstUnlockShowsOneCardUntilClosed() {
        unlock(); unlock()
        waitUntil("카드") { card().isNotEmpty() }
        assertTrue(card()[0].endsWith("아침 브리핑"))
        assertTrue(card()[1].endsWith("3~9° · 오후에 비, 우산 챙기세요"))
        assertEquals(listOf("닫기", "읽어 줘"), card().takeLast(2))
        ShadowLooper.idleMainLooper(10, TimeUnit.MINUTES)
        assertTrue(card().isNotEmpty())
        press("닫기")
        assertTrue(card().isEmpty())
        unlock()
        Thread.sleep(100); ShadowLooper.idleMainLooper()
        assertTrue(card().isEmpty())
        assertEquals(1, asked)
    }

    @Test fun staysQuietWhenOffLockedOrNotMorning() {
        app.settings.briefEnabled = false
        unlock()
        app.settings.briefEnabled = true
        now = today.atTime(3, 0)
        unlock()
        now = today.atTime(13, 0)
        unlock()
        now = today.atTime(7, 30)
        keyguard.setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        ShadowLooper.idleMainLooper()
        Thread.sleep(100); ShadowLooper.idleMainLooper()
        assertEquals(0, asked)
        assertNull(app.settings.briefShown)
    }

    @Test fun nothingToSayIsNotCountedAsShown() {
        weather = { null }
        unlock()
        waitUntil("날씨를 물음") { asked == 1 }
        Thread.sleep(200); ShadowLooper.idleMainLooper()
        assertTrue(card().isEmpty())
        assertNull(app.settings.briefShown)
        weather = { Weather(1, 2, "맑음", false) }
        unlock()
        waitUntil("카드") { card().isNotEmpty() }
    }

    @Test fun slowWeatherDoesNotHoldBackTheRest() {
        weather = { awaitCancellation() }
        coupon()
        unlock()
        waitUntil("날씨 없는 카드", 15_000) { card().any { "CU 쿠폰 오늘까지" in it } }
        assertTrue(card().none { "°" in it })
    }

    private fun coupon() = app.perks.replace(PerkBook(listOf(Perk("a", PerkKind.COUPON, "CU 쿠폰", "2천 원 할인", listOf("CU"), today.toString()))))
    private fun dueAtTen() = PerkAlerts.due(app.perks.book.value!!, today.atTime(10, 1)).size

    @Test fun shownCouponIsNotToldAgain() {
        coupon()
        assertEquals(1, dueAtTen())
        unlock()
        waitUntil("표시") { dueAtTen() == 0 }
    }

    @Test fun mutedChannelDoesNotSwallowTheCoupon() {
        coupon()
        nm.createNotificationChannel(NotificationChannel(VilleChannel.BRIEF.id, "b", NotificationManager.IMPORTANCE_NONE))
        unlock()
        waitUntil("날씨를 물음") { asked == 1 }
        Thread.sleep(200); ShadowLooper.idleMainLooper()
        assertTrue(card().isEmpty())
        assertEquals(1, dueAtTen())
    }

    @Test fun answersByVoiceAnyTimeWithChosenParts() {
        now = today.atTime(15, 0)
        app.settings.briefParts = setOf(BriefPart.PERK)
        coupon()
        var out = ""
        val t = Thread { out = kotlinx.coroutines.runBlocking { brief.answer() } }.apply { start() }
        waitUntil("답") { !t.isAlive }
        assertTrue(out.endsWith("\n혜택  CU 쿠폰 오늘까지"), out)
        assertEquals(0, asked, "끈 날씨는 묻지 않는다")
        app.perks.replace(PerkBook())
        val t2 = Thread { out = kotlinx.coroutines.runBlocking { brief.answer() } }.apply { start() }
        waitUntil("답") { !t2.isAlive }
        assertEquals(BriefText.NOTHING, out)
    }
}
