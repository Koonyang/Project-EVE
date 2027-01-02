package eve.core

import eve.core.calendar.CalScope
import eve.core.gauge.CountOp
import eve.core.gauge.Direction
import eve.core.gauge.GaugeKind
import eve.core.life.LifeKind
import eve.core.life.LifeQuery
import eve.core.life.SpendCategory
import eve.core.memory.MemoryTopic
import eve.core.perk.PerkKind
import eve.core.web.SearchKind

/**
 * AI가 시킬 수 있는 일. 묶음(Phone, Apps, …)마다 app의 처리기 하나가 맡는다.
 * 도구 설명·인자 해석·잠금 규칙은 `tools/`의 [eve.core.tools.Tool] 정의에 있다.
 */
sealed interface Action {
    sealed interface Phone : Action
    sealed interface Apps : Action
    sealed interface Screen : Action
    sealed interface Memory : Action
    sealed interface Life : Action
    sealed interface Perks : Action
    sealed interface Barcodes : Action
    sealed interface Calendar : Action
    sealed interface Web : Action
    sealed interface Compare : Action
    sealed interface Travel : Action
    sealed interface Tickets : Action
    sealed interface Gauge : Action

    /** days: 1=일 … 7=토 (java.util.Calendar 규약) */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String?, val days: List<Int>?) : Phone
    data class SetTimer(val seconds: Int, val label: String?) : Phone
    data class FindContact(val name: String) : Phone
    data class SendSms(val to: String, val body: String) : Phone
    data class Call(val to: String) : Phone
    data class DeviceControl(val op: DeviceOp, val value: Int?, val stream: VolumeStream) : Phone

    data class OpenApp(val name: String) : Apps
    data class SearchInApp(val app: String, val query: String) : Apps
    data class OpenUrl(val url: String) : Apps
    /** 마주 앉은 상대와 말하는 통역 화면을 연다. language가 null이면 마지막에 쓴 언어. */
    data class Interpret(val language: String?) : Apps

    data class RunRoutine(val name: String) : Screen
    /** 정한 시각에 루틴을 할지 물어보기. time이 null이면 끈다. */
    data class ScheduleRoutine(val name: String, val time: eve.core.routine.RoutineTime?) : Screen
    data class OperateScreen(val goal: String, val app: String?) : Screen
    /** 지금 보고 있는 화면의 글자를 읽는다("이거 봐줘"). */
    data class LookAtScreen(val question: String?) : Screen

    data class Remember(val fact: String, val topic: MemoryTopic? = null) : Memory
    data class Forget(val fact: String) : Memory
    data class RecallMemory(val query: String) : Memory

    /** valueText는 말한 그대로("9천 원"). 숫자는 앱이 읽는다. date: YYYY-MM-DD, null이면 오늘. */
    data class LogEntry(
        val kind: LifeKind, val name: String, val valueText: String, val category: SpendCategory? = null,
        val date: String? = null, val refund: Boolean = false, val confirmed: Boolean = false,
        /** 결제 문자로 적힌 같은 금액이 있어도 따로 적는다. */
        val separate: Boolean = false,
    ) : Life
    data class QueryLog(val query: LifeQuery) : Life
    data class EditLog(
        val target: String, val valueText: String? = null, val name: String? = null, val category: SpendCategory? = null,
        val date: String? = null, val delete: Boolean = false,
    ) : Life

    /** target이 있으면 저장한 것을 고친다. 이때 null인 것은 그대로 둔다. until: YYYY-MM-DD. */
    data class SavePerk(
        val kind: PerkKind?, val name: String?, val benefit: String?, val places: List<String>? = null, val until: String? = null,
        val note: String? = null, val app: String? = null, val target: String? = null,
        /** 웹에서 찾은 내용이면 사용자가 맞다고 해야(confirmed) 저장한다. */
        val fromWeb: Boolean = false, val confirmed: Boolean = false,
    ) : Perks
    data class FindPerk(val where: String?, val amount: Long? = null) : Perks
    data class RemovePerk(val target: String) : Perks

    /** 저장한 바코드를 화면에 띄운다. */
    data class ShowBarcode(val target: String) : Barcodes
    /** 지금 화면에 보이는 바코드를 읽어 혜택 지갑에 저장한다. */
    data class SaveBarcode(val name: String, val kind: PerkKind?) : Barcodes
    /** 저장한 바코드가 지금 화면의 것과 같은지 폰 안에서 견준다. */
    data class CompareBarcode(val target: String) : Barcodes

    /** from/to: YYYY-MM-DD (to 포함). */
    data class CalendarList(val from: String, val to: String) : Calendar
    data class CalendarAdd(val title: String, val start: String, val end: String?, val place: String?, val repeat: String?) : Calendar
    data class CalendarUpdate(
        val ref: String, val title: String?, val start: String?, val end: String?, val place: String?, val scope: CalScope?,
    ) : Calendar
    data class CalendarDelete(val ref: String, val scope: CalScope?) : Calendar

    data class WebSearch(val query: String, val kind: SearchKind) : Web
    data class ReadPage(val url: String) : Web

    /** 둘을 조사해 레포트를 만든다. 오래 걸려서 시작만 하고 바로 답한다. product가 false면 요금제·여행지 같은 것. */
    data class CompareReport(val a: String, val b: String, val focus: List<String>, val product: Boolean) : Compare

    /** arriveBy: YYYY-MM-DDTHH:mm */
    data class TravelTime(val to: String, val arriveBy: String?) : Travel
    data class DepartureAlert(val to: String, val arriveBy: String) : Travel
    data class DepartureCancel(val to: String, val arriveBy: String? = null) : Travel
    /** 지금 있는 곳에서 가까운 곳을 찾는다. */
    data class NearbyPlace(val query: String) : Travel

    /** 지금 타고 가는 차에서 내릴 곳에 다 오면 깨운다. */
    data class RideWake(val to: String) : Travel
    data object RideStop : Travel
    data object RideLeft : Travel

    /** 시외버스 빈자리 감시. date: YYYY-MM-DD, start/end: HH:mm */
    data class TicketWatchStart(val from: String, val to: String, val date: String, val start: String, val end: String, val seats: Int = 1) : Tickets
    data object TicketWatchList : Tickets
    data class TicketWatchStop(val target: String) : Tickets

    /** 방위를 재서 [to]가 어느 쪽인지 말하고 나침반 화면을 연다. */
    data class FindDirection(val to: Direction) : Gauge
    data class Count(val op: CountOp, val amount: Int = 1) : Gauge
    data class OpenGauge(val kind: GaugeKind) : Gauge

    /** 오늘 날씨·일정·끝나가는 혜택·지출을 한 번에. */
    data object DailyBrief : Action
    /** 잠들어서 끈 영상을 어디까지 봤는지. */
    data object LastWatched : Action
    /** 마트 할인 재료로 메뉴 추천. */
    data class SuggestMeal(val ask: eve.core.food.FoodAsk) : Action
    data object GenshinStatus : Action
    data object SilverStatus : Action
    data class SetSilverEnergy(val energy: Int) : Action

    data class Calculate(val expr: String) : Action
}
