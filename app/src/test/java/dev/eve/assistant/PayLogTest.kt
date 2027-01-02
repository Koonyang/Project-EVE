package dev.eve.assistant

import android.app.Notification
import android.app.NotificationManager
import android.os.Bundle
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.aware.EveNotificationListener
import dev.eve.assistant.data.LifeStore
import eve.core.life.LifeBook
import eve.core.life.PayAsk
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PayLogTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val listener by lazy { Robolectric.buildService(EveNotificationListener::class.java).create().get() }
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val book get() = app.lifeLog.book.value!!

    private fun sms(shop: String, won: String = "12,300") =
        "[Web발신]\nNH카드1*2*승인\n홍*동\n${won}원 (일시불)\n${LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))}\n$shop"

    private fun post(vararg texts: String, sender: String = "1588-0000") {
        val n = Notification.Builder(app, "c").setContentTitle(sender).setContentText(texts.last()).build()
        if (texts.size > 1) n.extras.putParcelableArray(Notification.EXTRA_MESSAGES,
            texts.map { t -> Bundle().apply { putCharSequence("text", t); putLong("time", System.currentTimeMillis()) } }.toTypedArray())
        @Suppress("DEPRECATION")
        listener.onNotificationPosted(StatusBarNotification("com.samsung.android.messaging", "com.samsung.android.messaging", 1, null, 1, 1, 0, n,
            Process.myUserHandle(), System.currentTimeMillis()))
    }

    @Before fun setUp() {
        FakeKeyStore.install()
        app.payLog.enabled = true
        app.settings.payLogSenders = setOf("15880000")
    }

    @Test fun noticeBecomesARecordOnce() {
        post(sms("한빛상회"), sms("온누리약국", "4,000")) // 한 알림에 쌓인 두 건
        waitUntil("두 건") { book.entries.size == 2 }
        assertEquals(listOf("한빛상회", "온누리약국"), book.entries.map { it.name })
        val shown = nm.activeNotifications.first { it.tag == book.entries[0].id }.notification
        assertEquals(listOf("분류 바꾸기", "지우기"), shown.actions.map { it.title })
        assertFalse(shown.publicVersion.extras.toString().contains("한빛"))
        app.lifeLog.remove(book.entries[0].id)
        post(sms("한빛상회"), sms("새 가게"))
        waitUntil("새 가게만") { book.entries.any { it.name == "새 가게" } }
        assertEquals(listOf("온누리약국", "새 가게"), book.entries.map { it.name })
    }

    @Test fun strangerIsAskedAndTheQuestionSurvivesRestart() {
        post(sms("한빛상회"), sender = "010-0000-0000")
        waitUntil("묻기") { book.asks.size == 1 }
        val ask = LifeStore(app, app.settings).book.value!!.asks.single()
        assertEquals(PayAsk.SENDER, ask.why)
        assertEquals("기타로 적었어요.", app.payLog.answer(ask.id, true))
        assertTrue("01000000000" in app.settings.payLogSenders)
        assertEquals("이미 답한 결제예요.", app.payLog.answer(ask.id, true))
        assertEquals(1, book.entries.size)
    }

    @Test fun failedSaveSaysSo() {
        app.lifeLog // 파일을 먼저 연다
        val block = File(app.filesDir, "life_log.enc.tmp").apply { mkdirs() }
        File(block, "x").writeText("x")
        post(sms("한빛상회"))
        waitUntil("실패 알림") { nm.activeNotifications.any { it.tag == "failed" } }
        assertTrue(book.entries.isEmpty())
        block.deleteRecursively()
        post(sms("한빛상회")) // 표식도 안 남아서 다시 오면 적힌다
        waitUntil("다시 적힘") { book.entries.size == 1 }
    }

    /** 꺼져 있으면 적지 않고, 꺼져 있어도 결제 문자는 AI로 가지 않는다. */
    @Test fun paymentNeverGoesToAi() {
        val server = MockWebServer().apply { repeat(3) { enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"{}"}}]}""")) }; start() }
        app.payLog.enabled = false
        app.settings.run { baseUrl = server.url("/v1").toString(); apiKey = "k"; model = "m"; noticeAwareEnabled = true }
        post(sms("한빛상회"))
        post("무료 체험 신청하세요 특가")
        val sent = server.takeRequest(10, TimeUnit.SECONDS)
        assertNotNull(sent)
        assertTrue(sent!!.body.readUtf8().contains("무료 체험"))
        Thread.sleep(300)
        assertEquals(1, server.requestCount)
        assertEquals(LifeBook(), book)
        server.shutdown()
    }

    /** (광고) 표시가 있으면 AI에 묻지 않고 폰에서 판정한다. */
    @Test fun markedAdIsJudgedOnThePhone() {
        app.settings.run { baseUrl = ""; apiKey = ""; noticeAwareEnabled = true }
        val open = android.app.PendingIntent.getActivity(app, 0, android.content.Intent("x"), android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(app, "c").setContentTitle("02-123-4567").setContentText("[Web발신]\n(광고) 특가").setContentIntent(open).build()
        @Suppress("DEPRECATION")
        listener.onNotificationPosted(StatusBarNotification("com.samsung.android.messaging", "com.samsung.android.messaging", 1, null, 1, 1, 0, n,
            Process.myUserHandle(), System.currentTimeMillis()))
        assertTrue(nm.activeNotifications.any { it.notification.channelId == "ville_notice" })
    }

    @Test fun olderThanTurningOnIsSkipped() {
        val old = System.currentTimeMillis() - 1000
        app.payLog.receive("15880000", sms("한빛상회"), old - 1000)
        assertEquals(LifeBook(), book)
        app.payLog.receive("15880000", sms("한빛상회"), System.currentTimeMillis() + 1)
        assertEquals(1, book.entries.size)
        app.lifeLog.replace(LifeBook()); app.payLog.startOver()
        app.payLog.receive("15880000", sms("한빛상회"), old)
        assertEquals(LifeBook(), book)
    }
}
