package eve.core.axiom

import eve.core.Action
import eve.core.ActionExecutor
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class UsageLogTest {
    @Test fun usageEventNoPersonalData() {
        assertEquals(UsageEvent(5, "send_sms"), usageEventFor(Action.SendSms("010-1234", "몰래"), 5))
        assertEquals(UsageEvent(5, "call"), usageEventFor(Action.Call("010-1234"), 5))
        assertEquals(UsageEvent(5, "find_contact"), usageEventFor(Action.FindContact("엄마"), 5))
        assertEquals(UsageEvent(5, "open_app", app = "유튜브"), usageEventFor(Action.OpenApp("유튜브"), 5))
        assertEquals(UsageEvent(5, "run_routine", routine = "인강"), usageEventFor(Action.RunRoutine("인강"), 5))
        assertEquals(UsageEvent(5, "search_in_app", app = "네이버"), usageEventFor(Action.SearchInApp("네이버", "맛집"), 5))
        assertEquals(UsageEvent(5, "set_alarm"), usageEventFor(Action.SetAlarm(7, 0, "출근", null), 5))
        assertEquals(UsageEvent(5, "open_url"), usageEventFor(Action.OpenUrl("https://x.y/secret"), 5))
        assertEquals(UsageEvent(5, "operate_screen", app = "쿠팡"), usageEventFor(Action.OperateScreen("출석체크", "쿠팡"), 5))
        listOf(Action.Remember("x"), Action.Forget("x"), Action.RecallMemory("x"), Action.Calculate("1+1"))
            .plus(listOf(Action.RideWake("병원"), Action.LastWatched, Action.NearbyPlace("약국"), Action.TravelTime("병원", null), Action.DepartureAlert("병원", "2026-12-23T15:00"), Action.DepartureCancel("병원"), Action.Interpret("일본어")))
            .forEach { assertNull(usageEventFor(it, 5)) }
    }

    @Test fun pruneKeeps30Days() {
        val day = 24L * 3600 * 1000
        val now = 100 * day
        val ev = listOf(UsageEvent(now - 31 * day, "a"), UsageEvent(now - 29 * day, "b"))
        assertEquals(listOf("b"), pruneUsage(ev, now).map { it.tool })
    }

    @Test fun loggingExecutorRespectsToggleAndPassesResult() = runTest {
        val logged = mutableListOf<UsageEvent>()
        var on = false
        val inner = ActionExecutor { a -> if (a is Action.Call) error("boom") else "done" }
        val ex = LoggingExecutor(inner, { on }, { logged += it }, clock = { 7 })
        assertEquals("done", ex.execute(Action.OpenApp("a")))
        assertEquals(0, logged.size)
        on = true
        assertEquals("done", ex.execute(Action.OpenApp("a")))
        assertEquals(listOf(UsageEvent(7, "open_app", app = "a")), logged)
        assertFailsWith<IllegalStateException> { ex.execute(Action.Call("1")) }
        assertEquals(1, logged.size)
    }
}
