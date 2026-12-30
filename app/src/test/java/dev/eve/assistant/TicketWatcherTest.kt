package dev.eve.assistant

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.ticket.TicketWatcher
import eve.core.Action
import eve.core.ticket.BusCheck
import eve.core.ticket.BusRow
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TicketWatcherTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private var seats: Int? = 0
    private var calls = 0
    private var clock = System.currentTimeMillis()
    private var blocked = false
    private fun watcher() = TicketWatcher(app, app.settings, { clock }) { _, _, _ ->
        calls++
        if (blocked) BusCheck.Blocked else BusCheck.Seen("동서울", "속초", listOf(BusRow("18:30", seats)))
    }
    private val ask = Action.TicketWatchStart("동서울", "속초", LocalDate.now().plusDays(1).toString(), "18:00", "20:00")
    private fun later() = run { clock += 6 * 60_000 }

    @Before fun setUp() { FakeKeyStore.install(); watcher().go(Action.TicketWatchStop("전부")) }

    private fun TicketWatcher.go(a: Action.Tickets) = runBlocking { run(a) }
    private fun TicketWatcher.tickNow() = runBlocking { later(); tick() }

    @Test fun ringsWhenASeatOpensThenWaitsForTheUser() {
        val w = watcher()
        assertTrue("감시 시작함" in w.go(ask))
        assertEquals(1, alarms.size)
        w.tickNow()
        assertEquals(0, nm.activeNotifications.size)
        seats = 2
        w.tickNow()
        val ring = nm.activeNotifications.map { it.notification }.single { it.channelId == "ticket_ring" }
        assertTrue(ring.flags and Notification.FLAG_INSISTENT != 0)
        assertEquals(60_000, ring.timeoutAfter)
        assertEquals("표 빈자리가 났어요", ring.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(alarms.isEmpty())
        val before = calls
        w.tickNow()
        assertEquals(before, calls)
    }

    @Test fun watchSurvivesARestartAndStopsByVoice() {
        watcher().go(ask)
        val again = watcher()
        assertTrue("속초" in again.go(Action.TicketWatchList))
        assertTrue("껐음" in again.go(Action.TicketWatchStop("속초")))
        assertEquals("보고 있는 표 없음", again.go(Action.TicketWatchList))
        assertTrue(alarms.isEmpty())
    }

    @Test fun doesNotVisitTheSiteEarly() {
        val w = watcher()
        w.go(ask)
        runBlocking { w.tick() }
        assertEquals(1, calls)
    }

    @Test fun saysSoWhenTheSiteBlocksUs() {
        val w = watcher()
        w.go(ask)
        blocked = true
        w.tickNow()
        assertNotNull(nm.activeNotifications.single { it.notification.channelId == "ticket_info" })
        assertEquals("보고 있는 표 없음", w.go(Action.TicketWatchList))
    }
}
