package dev.eve.assistant

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.card.VilleChannel
import dev.eve.assistant.card.VilleNotices
import eve.core.card.CardKind
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

/** 알림과 질문이 빌레 카드로 떠서, 정한 때까지 남는지. */
@RunWith(RobolectricTestRunner::class)
class VilleCardsTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val service = Robolectric.buildService(EveAccessibilityService::class.java).create()
    private val svc = service.get()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))

    @Before fun connect() {
        FakeKeyStore.install()
        EveAccessibilityService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(svc)
    }

    @After fun disconnect() { service.destroy() }

    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun post(id: Int, title: String, ch: VilleChannel = VilleChannel.DEPARTURE, kind: CardKind = ch.kind) = VilleNotices.post(
        app, ch, "t", id, VilleNotices.builder(app, ch, title, "본문", "가림"), title, "본문", listOf(VilleNotices.close("t", id)), kind)

    private fun note(id: Int): Notification = nm.activeNotifications.single { it.id == id }.notification
    private fun Notification.isQuiet() = groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY
    private fun press(label: String) = cardViews(svc).single { it.text.toString() == label }.performClick()
    private fun lock(on: Boolean) {
        keyguard.setKeyguardLocked(on)
        app.sendBroadcast(Intent(if (on) Intent.ACTION_SCREEN_OFF else Intent.ACTION_USER_PRESENT))
        pass(0)
    }

    @Test fun alarmStaysUntilPressed() {
        post(1, "2:30에 출발해")
        assertEquals(listOf("${app.settings.assistantName} · 출발 알림", "2:30에 출발해", "본문", "닫기"), cardTexts(svc))
        assertTrue(note(1).isQuiet(), "카드가 떴으니 팝업은 겹치지 않는다")
        pass(10 * 60_000)
        assertEquals(4, cardTexts(svc).size)
        press("닫기")
        assertTrue(cardTexts(svc).isEmpty())
        assertEquals("2:30에 출발해", note(1).extras.getString(Notification.EXTRA_TITLE), "알림창 기록은 남는다")
    }

    @Test fun resultLeavesByItselfAndTheQuestionComesBack() {
        post(1, "차단할까요?", VilleChannel.NOTICE)
        VilleCards.result(app, "저장했어요")
        assertTrue("저장했어요" in cardTexts(svc))
        pass(3_000)
        VilleCards.result(app, "또 저장했어요")
        pass(4_000)
        assertTrue("또 저장했어요" in cardTexts(svc), "새 결과는 6초를 새로 센다")
        pass(2_500)
        assertTrue("차단할까요?" in cardTexts(svc))
    }

    @Test fun lockedPhoneShowsOnlyTheHiddenNoticeUntilUnlocked() {
        lock(true)
        post(1, "2:30에 출발해")
        assertTrue(cardTexts(svc).isEmpty())
        assertFalse(note(1).isQuiet(), "카드가 못 뜨면 알림이 소리를 낸다")
        assertEquals("가림", note(1).publicVersion.extras.getString(Notification.EXTRA_TITLE))
        lock(false)
        assertTrue("2:30에 출발해" in cardTexts(svc))
        lock(true)
        assertTrue(cardTexts(svc).isEmpty())
    }

    /** 움직임이 한 번도 안 그려져도 글은 보여야 한다. 진동만 오고 카드가 안 보이면 안 된다. */
    @Test fun cardIsVisibleFromTheFirstFrame() {
        post(1, "2:30에 출발해")
        val title = cardViews(svc).single { it.text.toString() == "2:30에 출발해" }
        assertTrue(generateSequence<View>(title) { it.parent as? View }.all { it.alpha == 1f })
    }

    /** 잠금 해제 신호는 시스템이 아니라 시스템 UI 앱이 보내서, 밖에 닫힌 수신기는 진짜 폰에서 못 받는다. */
    @Test fun unlockSignalFromSystemUiIsAccepted() {
        val all = shadowOf(app).registeredReceivers.filter { it.intentFilter.hasAction(Intent.ACTION_USER_PRESENT) }
        assertEquals(3, all.size, "카드와 아침 브리핑과 루틴 시각")
        all.forEach { assertEquals(0, it.flags and Context.RECEIVER_NOT_EXPORTED) }
    }

    @Test fun cardLeavesWithItsNotice() {
        post(1, "차단할까요?", VilleChannel.NOTICE)
        nm.cancel("t", 1)
        pass(5_000)
        assertTrue(cardTexts(svc).isEmpty())
    }

    @Test fun aKindTheUserTurnedOffStaysOff() {
        nm.createNotificationChannel(NotificationChannel(VilleChannel.PERK.old, "혜택", NotificationManager.IMPORTANCE_NONE))
        post(1, "혜택", VilleChannel.PERK)
        assertEquals(NotificationManager.IMPORTANCE_NONE, nm.getNotificationChannel(VilleChannel.PERK.id).importance)
        assertNull(nm.getNotificationChannel(VilleChannel.PERK.old))
        assertTrue(cardTexts(svc).isEmpty())
    }

    @Test fun aFreshCardIgnoresAStrayTap() {
        post(1, "먼저")
        pass(1_000)
        post(2, "나중")
        press("닫기")
        assertTrue("나중" in cardTexts(svc))
        pass(600)
        press("닫기")
        assertTrue("먼저" in cardTexts(svc))
    }

    @Test fun confirmIsAskedEvenWhileTheScreenIsOperatedAndGivesUpAfterAMinute() {
        post(1, "2:30에 출발해")
        VilleCards.hold()
        assertTrue(cardTexts(svc).isEmpty(), "화면 조작 중에는 비켜 있는다")
        val scope = CoroutineScope(Dispatchers.Main)
        val yes = scope.async { VilleCards.ask("'결제' 누를까요?") }
        pass(1_000)
        press("네")
        waitUntil("답") { yes.isCompleted }
        assertTrue(yes.getCompleted())
        val none = scope.async { VilleCards.ask("'결제' 누를까요?") }
        pass(59_000)
        assertFalse(none.isCompleted)
        assertNotEquals(emptyList(), cardTexts(svc))
        pass(2_000)
        assertFalse(none.getCompleted())
        assertTrue(cardTexts(svc).isEmpty())
        VilleCards.release()
        assertTrue("2:30에 출발해" in cardTexts(svc))
    }

    @Test fun withoutAccessibilityItFallsBackToNoticeAndToast() {
        service.destroy()
        post(1, "2:30에 출발해")
        assertFalse(note(1).isQuiet())
        VilleCards.result(app, "차단했어요.")
        assertEquals("${app.settings.assistantName}: 차단했어요.", ShadowToast.getTextOfLatestToast())
    }
}
