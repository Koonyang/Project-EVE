package eve.core.ride

import eve.core.EveJson
import eve.core.travel.GeoPoint
import eve.core.travel.Place
import eve.core.travel.TransitRoute
import kotlinx.serialization.Serializable

@Serializable
data class RideStop(val name: String, val point: GeoPoint)

/** 탈것 하나. stops는 타는 곳부터 내리는 곳까지. */
@Serializable
data class RideLeg(val line: String, val rail: Boolean, val stops: List<RideStop>, val seconds: Int) {
    /** 정거장 사이 평균 시간(초). */
    val pace: Int get() = (if (seconds > 0) seconds / (stops.size - 1) else UNKNOWN_PACE).coerceAtLeast(30)

    private companion object { const val UNKNOWN_PACE = 120 }
}

/** 타고 갈 길. legs가 비면 정거장을 몰라 거리로만 깨운다. */
@Serializable
data class RidePlan(
    val to: String, val goal: GeoPoint, val legs: List<RideLeg> = emptyList(), val minutes: Int? = null,
    /** 정거장을 모르는 까닭. */
    val why: String? = null,
) {
    val stops: Int get() = legs.sumOf { it.stops.size - 1 }
    val rail: Boolean get() = legs.any { it.rail }
}

sealed interface RideStart {
    data class Ready(val plan: RidePlan) : RideStart
    data class Missed(val reason: String) : RideStart
}

private fun station(s: String) = s.filterNot { it.isWhitespace() }.substringBefore('(').removeSuffix("역")

/** 역 이름을 말했으면 그 역에서 내리는 지하철·기차 길을 먼저 고른다. 버스로 근처까지 가는 길을 고르면 세는 정거장이 어긋난다. */
fun ridePlan(said: String, place: Place, routes: List<TransitRoute>): RidePlan {
    val known = routes.filter { it.legs.isNotEmpty() }
    val names = setOf(station(said), station(place.name))
    val best = known.firstOrNull { r -> r.legs.last().let { station(it.stops.last().name) in names && (it.rail || !said.trim().endsWith("역")) } }
        ?: known.firstOrNull()
        ?: return RidePlan(place.name, place.point, why = "정거장 정보가 없어")
    return RidePlan(place.name, place.point, best.legs, best.minutes)
}

/** 앱이 죽어도 이어 가려고 적어 두는 것. 지나온 위치는 없다. */
@Serializable
data class RideSave(val plan: RidePlan, val startedAt: Long, val leg: Int = 0) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        fun decode(s: String?): RideSave? = s?.let { runCatching { EveJson.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

object RideText {
    fun started(p: RidePlan): String {
        if (p.legs.isEmpty()) return "${p.to} 가까이 가면 깨울게. ${p.why ?: "정거장을 몰라"}. 그래서 정거장 수는 못 세고 거리로 봐"
        val changes = p.legs.dropLast(1).map { it.stops.last().name }
        return "${p.to}까지 ${p.stops}정거장" + p.minutes?.let { ", ${it}분쯤" }.orEmpty() +
            "(${p.legs.joinToString(" → ") { line(it.line).ifBlank { "노선 모름" } }}). 한 정거장 전에 깨울게" +
            if (changes.isEmpty()) "" else ". 갈아타는 ${changes.joinToString(", ")}에서도 깨울게"
    }

    fun progress(p: RidePlan, left: Int?, guess: Boolean): String =
        if (left == null) "${p.to}까지 가는 중" else "${p.to}까지 ${if (guess) "약 " else ""}${left}정거장"

    /** 제목과 이어폰으로 말할 내용. */
    fun alert(a: RideAlert): String {
        val isIt = a.stop + if (coda(a.stop) == 0) "예요" else "이에요"
        val change = a.change?.let { line(it) }?.let { it + if (coda(it) in setOf(0, RIEUL)) "로" else "으로" }
        return when (a.kind) {
            RideAlert.Kind.SOON -> "곧 $isIt. " + (change?.let { "$it 갈아탈 준비 하세요." } ?: "내릴 준비 하세요.")
            RideAlert.Kind.NOW -> "$isIt. " + (change?.let { "내려서 $it 갈아타세요!" } ?: "지금 내리세요!")
            RideAlert.Kind.PASSED -> "${a.stop}${if (coda(a.stop) == 0) "를" else "을"} 지나친 것 같아요. 다음에 내리세요."
        }
    }

    /** TMAP의 "간선:146"을 읽을 수 있게. */
    private fun line(s: String) = if (':' in s) s.substringAfter(':') + "번 버스" else s

    private const val RIEUL = 8
    /** 마지막 글자의 받침 번호. 없으면 0, 숫자는 읽는 소리로. */
    private fun coda(s: String): Int = when (val c = s.trim().last()) {
        in '가'..'힣' -> (c - '가') % 28
        in "178" -> RIEUL
        in "036" -> 21
        else -> 0
    }

    fun detail(a: RideAlert): String = if (a.guess) "위치가 안 잡혀서 시간과 흔들림으로 어림했어요. 창밖이나 안내를 확인하세요." else "일어났으면 눌러 주세요."
}
