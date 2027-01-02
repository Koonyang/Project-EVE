package dev.eve.assistant

import android.app.KeyguardManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.routine.RoutineTimer
import eve.core.routine.Routine
import eve.core.routine.RoutineTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/** 정한 시각이 지나고 잠금을 풀면 한 번만 묻고, 눌러야만 하는지. */
@RunWith(RobolectricTestRunner::class)
class RoutineTimerTest {
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val svc = Robolectric.setupService(EveAccessibilityService::class.java)
    private val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private var now = ZonedDateTime.now().withHour(20).withMinute(0)
    private val ran = mutableListOf<String>()
    private var free = true
    private val timer = RoutineTimer(app, { now }) { if (free) ran += it; free }

    @Before fun setUp() {
        FakeKeyStore.install()
        VilleCards.attach(svc)
        timer.attach(svc)
        timer.set(Routine("r1", "출석", listOf("출석"), "pkg", emptyList()), RoutineTime(21, 0))
    }

    @After fun tearDown() { timer.detach(svc); VilleCards.detach(svc) }

    private fun unlock() {
        keyguard.setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        ShadowLooper.idleMainLooper()
    }
    private fun card() = cardTexts(svc)
    private fun press(label: String) {
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS)
        cardViews(svc).single { it.text.toString() == label }.performClick()
        ShadowLooper.idleMainLooper()
    }

    @Test fun asksOnceAfterTheTimeAndRunsOnlyWhenPressed() {
        unlock()
        assertTrue(card().isEmpty())
        now = now.withHour(22)
        keyguard.setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)); ShadowLooper.idleMainLooper()
        assertTrue(card().isEmpty())
        unlock()
        assertTrue("'출석' 지금 할까요?" in card())
        assertTrue(ran.isEmpty())
        press("지금 해")
        assertEquals(listOf("출석"), ran)
        assertTrue(card().isEmpty())
        unlock()
        assertTrue(card().isEmpty())
    }

    @Test fun decliningDoesNotRun() {
        now = now.withHour(22); unlock()
        press("오늘은 됐어")
        unlock()
        assertTrue(card().isEmpty() && ran.isEmpty())
    }

    @Test fun busyKeepsTheQuestion() {
        now = now.withHour(22); unlock()
        free = false
        press("지금 해")
        ShadowLooper.idleMainLooper(20, TimeUnit.SECONDS)
        assertTrue("'출석' 지금 할까요?" in card())
    }

    @Test fun turningOffTakesTheCardAway() {
        now = now.withHour(22); unlock()
        timer.set(app.routines.routines.value.single { it.id == "r1" }, null)
        ShadowLooper.idleMainLooper()
        assertTrue(card().isEmpty())
        now = now.plusDays(1); unlock()
        assertTrue(card().isEmpty())
    }
}
