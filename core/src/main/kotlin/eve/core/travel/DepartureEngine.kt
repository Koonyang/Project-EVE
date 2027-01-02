package eve.core.travel

import eve.core.calendar.CalEvent
import eve.core.ride.RidePlan
import eve.core.ride.RideStart
import eve.core.ride.ridePlan
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val NEAR_M = 700.0
private const val HORIZON_MS = 24 * HOUR_MS
private const val CANCEL_HORIZON_MS = 30 * 24 * HOUR_MS
private const val NEAR_RECHECK_MS = 30 * MIN_MS
private const val ON_TIME_MS = 2 * MIN_MS
private const val PLACE_RETRY_MS = 30 * MIN_MS
/** TMAP에서 받은 좌표는 24시간 넘게 쓰지 않는다(약관). 계산할 시간을 빼고 23시간. */
private const val PLACE_KEEP_MS = 23 * HOUR_MS
private const val LOW_QUOTA = 2
/** 말한 역에서 내리는 경로를 고르려고 여러 개를 받는다. */
private const val RIDE_CHOICES = 5
private const val MAX_OPTIONS = 3
private const val MAX_CANCEL_OPTIONS = 5

/** 엔진이 기기에 바라는 것. 위치는 받아서 계산에만 쓰고 저장하지 않는다. */
interface DeparturePorts {
    val zone: ZoneId
    val bufferMin: Int
    val dailyLimit: Int
    val places: PlaceFinder
    val router: TransitRouter

    /** 기간 안 일정. 권한이 없거나 읽지 못하면 null. */
    suspend fun events(from: Long, to: Long): List<CalEvent>?
    suspend fun location(): GeoPoint?
    fun load(): DepartureBook
    fun save(b: DepartureBook)
    fun notify(n: DepartureNotice)

    /** 이미 띄운 알림을 치운다(없으면 아무 일도 없다). */
    fun dismiss(key: String)
}

/** 언제 계산하고 언제 알릴지 정한다. 깨울 때마다 tick을 부르고, 돌려준 시각에 다시 깨우면 된다. */
class DepartureEngine(private val ports: DeparturePorts, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    private var book = DepartureBook()

    /** 끄라고 했지만 계산 중이라 아직 저장하지 못한 것. 그 사이 알림이 나가지 않게 한다. */
    private val muting: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private suspend fun <T> withBook(block: suspend () -> T): T = lock.withLock { book = ports.load(); block() }

    private fun update(b: DepartureBook) { if (b != book) { book = b; ports.save(b) } }

    private fun today() = Instant.ofEpochMilli(now()).atZone(ports.zone).toLocalDate().toString()

    suspend fun tick(): Long? = withBook {
        val until = now() + HORIZON_MS
        val events = ports.events(now(), until)
        val before = book.prune(now())
        update(if (events != null) before.mergeCalendar(events.filter { it.begin <= until }, now(), until) else before)
        // 옮기거나 지운 일정의 옛 알림이 남아 있으면 헷갈린다.
        before.trips.filter { old -> book.trips.none { it.key == old.key && it.placeText == old.placeText } }.forEach { ports.dismiss(it.key) }
        val here = Here()
        for (key in book.trips.map { it.key }) {
            while (true) {
                val t = book.trips.first { it.key == key }
                val at = nextAt(t, ports.bufferMin) ?: break
                if (at > now()) break
                step(t, here)
            }
        }
        book.trips.mapNotNull { nextAt(it, ports.bufferMin) }.minOrNull()
    }

    /** 한 번 깨어난 동안에는 위치를 한 번만 잡는다. */
    private inner class Here {
        private var asked = false
        private var point: GeoPoint? = null
        suspend fun get(): GeoPoint? {
            if (!asked) { point = ports.location(); asked = true }
            return point
        }
    }

    /** 시각이 된 이동을 한 단계 나아가게 한다. 단계가 바뀌거나 다음 시각이 미래가 되므로 반복이 끝난다. */
    private suspend fun step(t: Trip, here: Here) {
        when (t.stage) {
            TripStage.PLANNED -> when {
                t.to == null -> findPlace(t, here)
                (t.foundAt ?: 0L) + PLACE_KEEP_MS <= now() -> findPlace(t.copy(to = null, foundAt = null, leadKnown = false), here)
                !t.leadKnown && now() < t.arriveAt - t.leadMs -> setLead(t, t.to, here)
                else -> firstRoute(t, t.to, here)
            }
            TripStage.FIRST_DONE -> secondRoute(t, here)
            TripStage.FINAL, TripStage.WARNED -> tell(t, here)
            TripStage.DONE -> Unit
        }
    }

    private suspend fun findPlace(t: Trip, here: Here) {
        val pick = try {
            ports.places.resolve(t.placeText)
        } catch (e: TravelException) {
            val due = t.arriveAt - t.leadMs
            if (now() < due) update(book.put(t.copy(retryAt = minOf(now() + PLACE_RETRY_MS, due))))
            else retryOrFail(t, placeReason(e.error))
            return
        }
        if (pick !is PlacePick.Found) {
            if (t.placeText in book.asked) return update(book.put(t.copy(stage = TripStage.DONE)))
            update(book.markAsked(t.placeText))
            return finish(t, unknownPlaceNotice(t))
        }
        setLead(t.copy(placeName = pick.place.name, retryAt = null, foundAt = now()), pick.place.point, here)
    }

    /** 먼 곳이면 일찍 계산하도록 정한다. 위치를 모르면 조금 뒤 다시 본다. */
    private suspend fun setLead(t: Trip, to: GeoPoint, here: Here) {
        val from = here.get()
        val due = t.arriveAt - t.leadMs
        update(book.put(when {
            from != null -> t.copy(to = to, leadMs = leadFor(distanceMeters(from, to)), leadKnown = true, retryAt = null)
            now() < due -> t.copy(to = to, retryAt = minOf(now() + PLACE_RETRY_MS, due))
            else -> t.copy(to = to)
        }))
    }

    private suspend fun firstRoute(t: Trip, to: GeoPoint, here: Here) {
        val from = here.get() ?: return retryOrFail(t, NO_LOCATION)
        if (distanceMeters(from, to) <= NEAR_M) {
            // 약속까지 한참 남았으면 다른 데 갔다 올 수도 있으니 나중에 다시 본다.
            val again = now() + NEAR_RECHECK_MS
            return update(book.put(if (again < t.arriveAt) t.copy(retryAt = again) else t.copy(stage = TripStage.DONE)))
        }
        val depart = t.arriveAt - (if (t.leadMs > DEFAULT_LEAD_MS) t.leadMs - HOUR_MS else HOUR_MS)
        val route = try {
            lookUp(from, to, depart)
        } catch (e: TravelException) {
            return if (e.error == TravelError.NETWORK) retryOrFail(t, routeReason(e.error))
            else finish(t, failedNotice(t, routeReason(e.error), ports.zone))
        }
        val first = t.copy(route = route, stage = TripStage.FIRST_DONE, retryAt = null)
        update(book.put(if (nextAt(first, ports.bufferMin)!! <= now()) first.copy(stage = TripStage.FINAL) else first))
    }

    private suspend fun secondRoute(t: Trip, here: Here) {
        val from = here.get()
        val to = t.to!!
        if (from != null && distanceMeters(from, to) <= NEAR_M) return update(book.put(t.copy(stage = TripStage.DONE)))
        val route = try {
            from?.let { lookUp(it, to, leaveAt(t, ports.bufferMin)!!) }
        } catch (e: TravelException) {
            null
        }
        update(book.put(t.copy(route = route ?: t.route, stale = route == null, stage = TripStage.FINAL)))
    }

    private suspend fun tell(t: Trip, here: Here) {
        val leave = leaveAt(t, ports.bufferMin)!!
        val at = now()
        // 예고할 시간이 거의 안 남았으면 정각 알림만 한다.
        if (t.stage == TripStage.FINAL && at >= leave - ON_TIME_MS && at < leave) return update(book.put(t.copy(stage = TripStage.WARNED)))
        val near = here.get()?.let { distanceMeters(it, t.to!!) <= NEAR_M } ?: false
        if (near || t.key in muting) return update(book.put(t.copy(stage = TripStage.DONE)))
        val kind = when {
            at < leave -> NoticeKind.SOON
            at <= leave + ON_TIME_MS -> NoticeKind.GO
            else -> NoticeKind.LATE
        }
        update(book.put(t.copy(stage = if (kind == NoticeKind.SOON) TripStage.WARNED else TripStage.DONE)))
        ports.notify(departureNotice(t, kind, at, ports.bufferMin, ports.zone))
    }

    /** 잠깐이면 풀릴 문제: 계산할 때가 된 뒤로 한 번만 더 해 보고 알린다. */
    private fun retryOrFail(t: Trip, reason: String) {
        if (t.retried) finish(t, failedNotice(t, reason, ports.zone))
        else update(book.put(t.copy(retryAt = now() + RETRY_MS, retried = true)))
    }

    private fun finish(t: Trip, n: DepartureNotice) {
        update(book.put(t.copy(stage = TripStage.DONE)))
        ports.notify(n)
    }

    private suspend fun lookUp(from: GeoPoint, to: GeoPoint, departAt: Long?): TransitRoute {
        spend()
        return ports.router.route(from, to, departAt?.coerceAtLeast(now()))
    }

    private fun spend() {
        if (book.used(today()) >= ports.dailyLimit) throw TravelException(TravelError.QUOTA)
        update(book.spend(today()))
    }

    /** 지금부터 타고 갈 길. 경로를 못 구해도 목적지를 알면 거리로 깨울 수 있어 [RidePlan]을 준다. */
    suspend fun planRide(to: String): RideStart = withBook {
        var plan: RidePlan? = null
        val reason = resolveFor(to) { place ->
            val from = ports.location() ?: return@resolveFor NO_LOCATION
            if (distanceMeters(from, place.point) <= NEAR_M) return@resolveFor "이미 근처야"
            plan = try {
                spend()
                ridePlan(to, place, ports.router.routes(from, place.point, null, RIDE_CHOICES))
            } catch (e: TravelException) {
                RidePlan(place.name, place.point, why = routeReason(e.error))
            }
            ""
        }
        plan?.let { RideStart.Ready(it) } ?: RideStart.Missed(reason)
    }

    suspend fun travelTime(to: String, arriveBy: Long?): String = withBook {
        resolveFor(to) { place ->
            val from = ports.location() ?: return@resolveFor NO_LOCATION
            val meters = distanceMeters(from, place.point)
            if (meters <= NEAR_M) return@resolveFor "이미 근처야(약 ${(meters / 100).roundToInt() * 100}m)"
            val r = try {
                lookUp(from, place.point, arriveBy?.minus(HOUR_MS))
            } catch (e: TravelException) {
                return@resolveFor routeReason(e.error)
            }
            val lines = if (r.lines.isEmpty()) "" else "(${r.lines.joinToString(" → ")})"
            val left = ports.dailyLimit - book.used(today())
            "${place.name}까지 대중교통 ${r.minutes}분, ${if (r.transfers > 0) "환승 ${r.transfers}번" else "환승 없음"}$lines" +
                arriveBy?.let { ". " + byWhen(it, r) }.orEmpty() +
                if (left <= LOW_QUOTA) " · 오늘 조회 ${left}번 남음" else ""
        }
    }

    private fun byWhen(arriveBy: Long, r: TransitRoute): String {
        val leave = arriveBy - (r.minutes + ports.bufferMin) * MIN_MS
        val by = dayHm(arriveBy, now(), ports.zone)
        return if (leave >= now()) "${by}까지 가려면 ${dayHm(leave, now(), ports.zone)}에 출발(여유 ${ports.bufferMin}분)"
        else "${by}까지는 ${lateText(now(), r.minutes, arriveBy)}"
    }

    suspend fun reserve(to: String, arriveBy: Long): String = withBook {
        if (arriveBy <= now()) return@withBook "이미 지난 시각이야"
        resolveFor(to) { place ->
            val lead = ports.location()?.let { leadFor(distanceMeters(it, place.point)) }
            update(book.put(Trip("voice:$arriveBy:${place.name}", null, to, arriveBy, voice = true,
                placeName = place.name, to = place.point, foundAt = now(), leadMs = lead ?: DEFAULT_LEAD_MS, leadKnown = lead != null,
                retryAt = if (lead == null && now() < arriveBy - DEFAULT_LEAD_MS) now() else null)))
            "${dayHm(arriveBy, now(), ports.zone)}까지 ${place.name}, 나갈 때 알려줄게"
        }
    }

    private suspend fun resolveFor(text: String, found: suspend (Place) -> String): String {
        val pick = try {
            ports.places.resolve(text)
        } catch (e: TravelException) {
            return placeReason(e.error)
        }
        return when (pick) {
            is PlacePick.Found -> found(pick.place)
            is PlacePick.Ambiguous -> "장소가 여러 곳이야. 어디인지 물어볼 것: " +
                pick.options.take(MAX_OPTIONS).joinToString(" / ") { "${it.name}(${it.address})" }
            PlacePick.None -> "장소를 못 찾았어: $text"
        }
    }

    private suspend fun upcoming(): List<Trip> {
        val events = ports.events(now(), now() + CANCEL_HORIZON_MS) ?: return emptyList()
        return DepartureBook().mergeCalendar(events, now()).trips.filter { t -> book.trips.none { it.key == t.key } }
    }

    suspend fun cancel(to: String, arriveBy: Long? = null): String = withBook {
        val word = to.filterNot { it.isWhitespace() }.lowercase()
        fun name(t: Trip) = "${t.placeName ?: t.placeText}" + t.title?.let { "($it)" }.orEmpty()
        fun match(t: Trip) = t.stage != TripStage.DONE && (arriveBy == null || t.arriveAt == arriveBy) &&
            listOfNotNull(t.placeName, t.placeText, t.title, name(t)).any { word in it.filterNot { c -> c.isWhitespace() }.lowercase() }
        // 아직 예약에 올라오지 않은 먼 날의 일정도 미리 끌 수 있다.
        val hits = book.trips.filter(::match).ifEmpty { upcoming().filter(::match) }.sortedBy { it.arriveAt }.take(MAX_CANCEL_OPTIONS)
        when (hits.size) {
            0 -> eve.core.Near.askFirst("오류: '$to' 출발 알림이 없음", (book.trips + upcoming()).filter { it.stage != TripStage.DONE }.sortedBy { it.arriveAt }.map(::name).distinct())
            1 -> hits.single().let { update(book.put(it.copy(stage = TripStage.DONE))); ports.dismiss(it.key); "${it.placeName ?: it.placeText} 출발 알림을 껐어" }
            else -> "여러 개야. 어느 것인지 물어볼 것: " + hits.joinToString(" / ") { t ->
                "${dayHm(t.arriveAt, now(), ports.zone)} ${name(t)}"
            }
        }
    }

    suspend fun mute(key: String) {
        muting += key
        try {
            withBook { update(book.mute(key)) }
        } finally {
            muting -= key
        }
    }

    /** tick이 끝나지 못했을 때 다시 깨울 시각. */
    fun wakeAfterFailure(): Long = ports.load().wakeAfterFailure(now(), ports.bufferMin)
}
