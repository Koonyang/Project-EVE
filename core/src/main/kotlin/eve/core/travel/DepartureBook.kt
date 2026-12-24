package eve.core.travel

import eve.core.calendar.CalEvent
import eve.core.calendar.ref
import kotlinx.serialization.Serializable

internal const val MIN_MS = 60_000L
internal const val HOUR_MS = 60 * MIN_MS
internal const val DEFAULT_LEAD_MS = 3 * HOUR_MS
internal const val RECHECK_MIN = 20
internal const val WARN_MIN = 10
internal const val RETRY_MS = 10 * MIN_MS
private const val FAR_SPEED_M_PER_H = 40_000.0

/** PLANNED → 1차 계산 → FIRST_DONE → 2차 계산 → FINAL → 예고 → WARNED → 정각 → DONE */
@Serializable
enum class TripStage { PLANNED, FIRST_DONE, FINAL, WARNED, DONE }

/** 알려 줄 이동 하나. to는 도착지 좌표이고, 현재 위치는 어디에도 저장하지 않는다. */
@Serializable
data class Trip(
    val key: String,
    val title: String?,
    val placeText: String,
    val arriveAt: Long,
    val voice: Boolean = false,
    val placeName: String? = null,
    val to: GeoPoint? = null,
    /** 도착지 좌표를 찾은 시각. 약관상 하루 넘게 쓰지 않으려고 둔다. */
    val foundAt: Long? = null,
    val leadMs: Long = DEFAULT_LEAD_MS,
    /** 위치를 알아서 거리에 맞게 leadMs를 정했는지. */
    val leadKnown: Boolean = false,
    val route: TransitRoute? = null,
    val stale: Boolean = false,
    val stage: TripStage = TripStage.PLANNED,
    val retryAt: Long? = null,
    /** 1차 계산이 잠깐 막혀서 이미 한 번 미뤘는지. */
    val retried: Boolean = false,
)

@Serializable
data class DepartureBook(
    val trips: List<Trip> = emptyList(),
    val quotaDay: String = "",
    val quotaUsed: Int = 0,
    /** 어딘지 모르겠다고 이미 물어본 장소. 매주 반복되는 일정마다 다시 묻지 않는다. */
    val asked: List<String> = emptyList(),
)

private const val MAX_ASKED = 50

fun DepartureBook.markAsked(place: String): DepartureBook = copy(asked = (asked - place + place).takeLast(MAX_ASKED))

fun DepartureBook.used(day: String): Int = if (quotaDay == day) quotaUsed else 0

fun DepartureBook.spend(day: String): DepartureBook = copy(quotaDay = day, quotaUsed = used(day) + 1)

fun DepartureBook.put(t: Trip): DepartureBook =
    if (trips.any { it.key == t.key }) copy(trips = trips.map { if (it.key == t.key) t else it }) else copy(trips = trips + t)

fun DepartureBook.mute(key: String): DepartureBook =
    copy(trips = trips.map { if (it.key == key) it.copy(stage = TripStage.DONE) else it })

fun DepartureBook.prune(now: Long): DepartureBook = copy(trips = trips.filter { it.arriveAt > now })

/**
 * 캘린더의 지금 상태에 맞춘다. 시각이나 장소가 바뀐 일정은 처음부터 다시, 사라진 일정은 버린다.
 * events는 until까지의 일정이라, 그보다 뒤의 이동(미리 꺼 둔 일정)은 그대로 둔다.
 */
fun DepartureBook.mergeCalendar(events: List<CalEvent>, now: Long, until: Long = Long.MAX_VALUE): DepartureBook {
    val old = trips.associateBy { it.key }
    val fresh = events
        .filter { e -> !e.allDay && !e.declined && !e.hidden && e.begin > now && e.place?.let { it.isNotBlank() && !isOnlinePlace(it) } == true }
        .distinctBy { Triple(it.begin, it.title, it.place) } // 같은 일정이 여러 캘린더에 있을 때
        .map { e ->
            old[e.ref]?.takeIf { it.placeText == e.place }?.copy(title = e.title) ?: Trip(e.ref, e.title, e.place!!, e.begin)
        }
    return copy(trips = trips.filter { it.voice || it.arriveAt > until } + fresh).prune(now)
}

/** 1차 계산을 일정보다 얼마나 먼저 할지. 먼 곳은 더 일찍. */
fun leadFor(meters: Double): Long = maxOf(DEFAULT_LEAD_MS, ((meters / FAR_SPEED_M_PER_H + 1) * HOUR_MS).toLong())

fun leaveAt(t: Trip, bufferMin: Int): Long? = t.route?.let { t.arriveAt - (it.minutes + bufferMin) * MIN_MS }

/** 다음에 할 일이 있는 시각. 할 일이 없으면 null, 바로 할 일이면 0. */
fun nextAt(t: Trip, bufferMin: Int): Long? {
    val leave = leaveAt(t, bufferMin)
    return when (t.stage) {
        TripStage.PLANNED -> t.retryAt ?: if (t.to == null) 0L else t.arriveAt - t.leadMs
        TripStage.FIRST_DONE -> leave?.minus(RECHECK_MIN * MIN_MS)
        TripStage.FINAL -> leave?.minus(WARN_MIN * MIN_MS)
        TripStage.WARNED -> leave
        TripStage.DONE -> null
    }
}

/** 처리를 끝내지 못했을 때 다시 깨울 시각. 밀린 일은 10분 뒤에 하되, 그 전에 때가 되는 알림은 제때 깨운다. */
fun DepartureBook.wakeAfterFailure(now: Long, bufferMin: Int): Long =
    minOf(now + RETRY_MS, trips.mapNotNull { nextAt(it, bufferMin) }.filter { it > now }.minOrNull() ?: Long.MAX_VALUE)
