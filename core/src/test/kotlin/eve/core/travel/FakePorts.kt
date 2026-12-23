package eve.core.travel

import eve.core.calendar.CalEvent
import java.time.LocalDateTime
import java.time.ZoneId

val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
val HOME = GeoPoint(37.5547, 126.9707)
val GANGNAM = GeoPoint(37.4979, 127.0276)

/** 2026-12-23 h:m (서울). */
fun at(h: Int, m: Int = 0, day: Int = 23): Long = LocalDateTime.of(2026, 12, day, h, m).atZone(SEOUL).toInstant().toEpochMilli()

fun event(begin: Long = at(15), place: String? = "강남역", id: Long = 1, title: String = "치과", allDay: Boolean = false) =
    CalEvent(id, begin, begin + 3_600_000, title, allDay, place)

class FakePorts(var clock: Long = at(9)) : DeparturePorts {
    override val zone = SEOUL
    override var bufferMin = 10
    override var dailyLimit = 10
    var events: List<CalEvent>? = listOf(event())
    var here: GeoPoint? = HOME
    var found: (String) -> List<Place> = { q -> listOf(Place(q, "서울", GANGNAM)) }
    var answer: () -> TransitRoute = { TransitRoute(42, 0, listOf("수도권2호선")) }
    val departs = mutableListOf<Long?>()
    val notices = mutableListOf<DepartureNotice>()
    var placeCalls = 0
    var book = DepartureBook()

    override suspend fun events(from: Long, to: Long) = events?.filter { it.begin <= to }
    var beforeLocation: suspend () -> Unit = {}
    override suspend fun location(): GeoPoint? { beforeLocation(); return here }
    override val places = object : PlaceFinder {
        override suspend fun find(query: String): List<Place> { placeCalls++; return found(query) }
    }
    override val router = object : TransitRouter {
        override suspend fun route(from: GeoPoint, to: GeoPoint, departAt: Long?): TransitRoute { departs += departAt; return answer() }
    }
    override fun load() = book
    override fun save(b: DepartureBook) { book = b }
    override fun notify(n: DepartureNotice) { notices += n }

    override fun dismiss(key: String) { dismissed += key }
    val dismissed = mutableListOf<String>()

    val engine = DepartureEngine(this) { clock }
    suspend fun tickAt(t: Long): Long? { clock = t; return engine.tick() }
    val kinds get() = notices.map { it.kind }
}
