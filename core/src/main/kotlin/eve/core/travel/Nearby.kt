package eve.core.travel

import kotlin.math.ceil
import kotlin.math.roundToInt

private const val MAX_NEARBY = 3
/** 실제 길은 직선보다 길다. */
private const val DETOUR = 1.3
private const val WALK_M_PER_MIN = 67.0
private const val WALKABLE_M = 3_000.0

/** 한 점 둘레에서 찾는다. 실패는 TravelException. */
interface NearbyFinder {
    suspend fun around(query: String, center: GeoPoint): List<Place>
}

sealed interface NearbyResult {
    data class Found(val text: String) : NearbyResult

    /** 직접 답하지 못한 까닭. 부른 쪽이 지도 앱을 대신 연다. */
    data class Missed(val reason: String) : NearbyResult
}

/** "제일 가까운 버스 정류장"처럼 말해도 검색어만 남긴다. */
fun nearbyQuery(text: String): String {
    val t = text.trim().replace(Regex("^((여기서|내|현재|제일|가장|가까운|근처|주변|위치|에서)\\s+)+"), "").trim().ifEmpty { text.trim() }
    return when (t.filterNot { it.isWhitespace() }) {
        "정류장", "정류소", "버스정류장", "버스정류소", "버스정거장" -> "버스정류장"
        else -> t
    }
}

/** 걸어서 걸리는 시간 어림(분). */
fun walkMinutes(meters: Double): Int = ceil(meters * DETOUR / WALK_M_PER_MIN).toInt().coerceAtLeast(1)

private fun distanceText(m: Double) =
    if (m < 1_000) "${((m / 10).roundToInt() * 10).coerceAtLeast(10)}m" else "${(m / 100).roundToInt() / 10.0}km"

suspend fun nearbyPlaces(finder: NearbyFinder, here: GeoPoint?, query: String): NearbyResult {
    if (here == null) return NearbyResult.Missed(NO_LOCATION)
    val near = try {
        finder.around(nearbyQuery(query), here)
    } catch (e: TravelException) {
        return NearbyResult.Missed(placeReason(e.error))
    }.map { it to distanceMeters(here, it.point) }.sortedBy { it.second }.distinctBy { it.first.name }.take(MAX_NEARBY)
    if (near.isEmpty()) return NearbyResult.Missed("근처에서 못 찾았어: $query")
    return NearbyResult.Found("가까운 순(직선거리, 도보 시간은 어림): " + near.joinToString(" / ") { (p, m) ->
        p.name + (if (p.address.isEmpty()) "" else "(${p.address})") + " ${distanceText(m)}" +
            if (m <= WALKABLE_M) ", 걸어서 약 ${walkMinutes(m)}분" else ""
    })
}
