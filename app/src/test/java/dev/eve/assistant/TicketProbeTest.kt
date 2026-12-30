package dev.eve.assistant

import android.app.AlarmManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.ticket.TicketProbe
import eve.core.ticket.PageShot
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TicketProbeTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val probe get() = app.ticketProbe
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @Before fun setUp() = probe.clear()

    @Test fun stopsAfterThreeHiddenRuns() {
        probe.start("https://example.com/")
        assertEquals(1, alarms.size)
        repeat(TicketProbe.RUNS) { i ->
            val job = app.scope.launch { probe.runHidden() }
            waitUntil("숨은 시험 ${i + 1}") { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10)); job.isCompleted }
        }
        assertEquals(0, probe.left.value)
        assertEquals(TicketProbe.RUNS, probe.lines.value.size)
        // 다 끝난 뒤 늦게 온 알람은 접속하지 않는다.
        runBlocking { probe.runHidden() }
        assertEquals(TicketProbe.RUNS, probe.lines.value.size)
    }

    @Test fun stoppingCancelsTheAlarm() {
        probe.start("https://example.com/")
        probe.stop()
        assertTrue(alarms.isEmpty())
        assertEquals(0, probe.left.value)
    }

    @Test fun recordIsKeptUntilCleared() {
        runBlocking { probe.record("화면 저장", PageShot(text = "18:30 부산 ".repeat(10)), 200, null) }
        assertTrue("화면 열림" in probe.lines.value.single())
        assertEquals(probe.lines.value, TicketProbe(app).lines.value)
        probe.clear()
        assertTrue(probe.lines.value.isEmpty())
    }
}
