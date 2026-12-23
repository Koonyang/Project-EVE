package eve.core.travel

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

private const val EARTH_M = 6_371_000.0
private const val SAME_SPOT_M = 1_000.0

@Serializable
data class GeoPoint(val lat: Double, val lng: Double)

/** 두 지점의 직선거리(m). */
fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).let { it * it }
    return 2 * EARTH_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

data class Place(val name: String, val address: String, val point: GeoPoint)

interface PlaceFinder {
    suspend fun find(query: String): List<Place>
}

sealed interface PlacePick {
    data class Found(val place: Place) : PlacePick
    data class Ambiguous(val options: List<Place>) : PlacePick
    data object None : PlacePick
}

enum class TravelError { KEY, QUOTA, NETWORK, NO_ROUTE, SERVER }

/** message에는 좌표·키를 넣지 않는다. */
class TravelException(val error: TravelError, message: String = error.name) : Exception(message)

private fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()

private fun sameSpot(places: List<Place>) =
    places.all { a -> places.all { b -> distanceMeters(a.point, b.point) <= SAME_SPOT_M } }

/** 확실할 때만 고른다: 이름이 똑같은 곳이 한군데거나, 결과가 모두 한곳에 모여 있을 때. */
fun pickPlace(query: String, places: List<Place>): PlacePick {
    if (places.isEmpty()) return PlacePick.None
    val exact = places.filter { norm(it.name) == norm(query) }
    val pool = exact.ifEmpty { places }
    return if (sameSpot(pool)) PlacePick.Found(pool.first()) else PlacePick.Ambiguous(pool)
}

/** 캘린더 장소는 "이름, 주소"일 때가 많아 이름만으로도 찾아본다. */
fun placeQueries(text: String): List<String> {
    val t = text.trim()
    return listOf(t, t.substringBefore(',').substringBefore('(').trim()).filter { it.isNotEmpty() }.distinct()
}

private val ONLINE_PART = Regex("https?://|\\bzoom\\b|\\bteams\\b|\\b(google|구글)\\s*(meet|미트)\\b|온라인|화상|비대면", RegexOption.IGNORE_CASE)
private val ONLINE_WHOLE = setOf("줌", "meet", "구글미트", "웨비나")

fun isOnlinePlace(text: String): Boolean = ONLINE_PART.containsMatchIn(text) || norm(text) in ONLINE_WHOLE

private val METRO = setOf("서울", "부산", "대구", "인천", "광주", "대전", "울산", "세종")
private val CITY = Regex("([가-힣]+?)(특별자치시|특별시|광역시|시)")
private val DISTRICT = Regex("[가-힣]+[구군]")
private val NOT_DISTRICT = listOf("입구", "출구", "비상구")

/** "이름, 주소"의 주소에서 시·구·군만. 다른 도시의 같은 이름을 고르지 않게 맞춰 본다. */
private fun regions(text: String): List<String> =
    text.substringAfter(',', "").split(' ', ',').mapNotNull { w ->
        when {
            w in METRO -> w
            CITY.matches(w) -> CITY.matchEntire(w)!!.groupValues[1]
            DISTRICT.matches(w) && NOT_DISTRICT.none { w.endsWith(it) } -> w
            else -> null
        }
    }

suspend fun PlaceFinder.resolve(text: String): PlacePick {
    val queries = placeQueries(text)
    val name = queries.lastOrNull() ?: return PlacePick.None
    val regions = regions(text)
    var unsure: PlacePick = PlacePick.None
    for (q in queries) {
        val found = find(q)
        if (found.isEmpty()) continue
        val pick = pickPlace(name, found.filter { p -> regions.all { it in p.address } })
        if (pick is PlacePick.Found) return pick
        if (unsure is PlacePick.None) unsure = if (pick is PlacePick.Ambiguous) pick else PlacePick.Ambiguous(found)
    }
    return unsure
}
