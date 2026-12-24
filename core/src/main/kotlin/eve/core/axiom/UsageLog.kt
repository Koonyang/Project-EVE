package eve.core.axiom

import eve.core.Action
import eve.core.ActionExecutor
import kotlinx.serialization.Serializable

/** 루틴 제안용 사용 기록. 대화 원문·연락처·번호·문자·검색어·주소는 남기지 않는다. */
@Serializable
data class UsageEvent(val at: Long, val tool: String, val app: String? = null, val routine: String? = null)

fun usageEventFor(action: Action, at: Long): UsageEvent? = when (action) {
    is Action.SetAlarm -> UsageEvent(at, "set_alarm")
    is Action.SetTimer -> UsageEvent(at, "set_timer")
    is Action.FindContact -> UsageEvent(at, "find_contact")
    is Action.SendSms -> UsageEvent(at, "send_sms")
    is Action.Call -> UsageEvent(at, "call")
    is Action.OpenApp -> UsageEvent(at, "open_app", app = action.name)
    is Action.SearchInApp -> UsageEvent(at, "search_in_app", app = action.app)
    is Action.OpenUrl -> UsageEvent(at, "open_url")
    is Action.RunRoutine -> UsageEvent(at, "run_routine", routine = action.name)
    is Action.OperateScreen -> UsageEvent(at, "operate_screen", app = action.app)
    is Action.DeviceControl -> UsageEvent(at, "device_control")
    is Action.CalendarList, is Action.CalendarAdd, is Action.CalendarUpdate, is Action.CalendarDelete, is Action.WebSearch, is Action.ReadPage -> null
    is Action.TravelTime, is Action.NearbyPlace, is Action.DepartureAlert, is Action.DepartureCancel, is Action.Interpret -> null
    is Action.Remember, is Action.Forget, is Action.RecallMemory, is Action.Calculate, is Action.LookAtScreen -> null
}

fun pruneUsage(events: List<UsageEvent>, now: Long, days: Int = 30): List<UsageEvent> =
    events.filter { now - it.at <= days * 24L * 3600 * 1000 }

/** 실행에 성공한 동작만 기록한다(설정에서 켰을 때만). */
class LoggingExecutor(
    private val inner: ActionExecutor,
    private val enabled: () -> Boolean,
    private val sink: (UsageEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : ActionExecutor {
    override suspend fun execute(action: Action): String {
        val out = inner.execute(action)
        if (enabled()) usageEventFor(action, clock())?.let { e -> runCatching { sink(e) } }
        return out
    }
}
