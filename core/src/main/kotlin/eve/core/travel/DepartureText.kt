package eve.core.travel

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val MD_HM = DateTimeFormatter.ofPattern("M/d HH:mm")
internal const val NO_LOCATION = "현재 위치를 못 잡았어"

enum class NoticeKind { SOON, GO, LATE, FAILED, UNKNOWN_PLACE }

data class DepartureNotice(
    val key: String, val kind: NoticeKind, val title: String, val text: String,
    val to: GeoPoint?, val placeName: String?,
)

internal fun hm(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).format(HM)

/** 오늘이면 시각만, 다른 날이면 날짜까지. */
internal fun dayHm(ms: Long, now: Long, zone: ZoneId): String {
    val z = Instant.ofEpochMilli(ms).atZone(zone)
    return z.format(if (z.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) HM else MD_HM)
}

fun routeReason(e: TravelError): String = when (e) {
    TravelError.KEY -> "TMAP 키를 확인해 줘"
    TravelError.QUOTA -> "오늘 길찾기 조회를 다 썼어"
    TravelError.NETWORK -> "인터넷 연결이 안 됐어"
    TravelError.NO_ROUTE -> "대중교통 경로가 없어"
    TravelError.SERVER -> "길찾기 서버 오류"
}

internal fun placeReason(e: TravelError): String = when (e) {
    TravelError.KEY -> "TMAP 키로 장소를 못 찾았어. openapi.sk.com에서 'TMAP' 상품도 신청했는지 확인해 줘"
    TravelError.QUOTA -> "오늘 장소 검색을 다 썼어"
    TravelError.NETWORK -> routeReason(e)
    TravelError.NO_ROUTE, TravelError.SERVER -> "장소 검색 서버 오류"
}

/** 지금 나갔을 때의 문장. */
internal fun lateText(now: Long, minutes: Int, arriveAt: Long): String {
    val lateMs = now + minutes * MIN_MS - arriveAt
    return if (lateMs > 0) "지금 나가도 ${(lateMs + MIN_MS - 1) / MIN_MS}분 늦어" else "지금 바로 나가야 해"
}

private fun appointment(t: Trip, zone: ZoneId) = "${t.placeName ?: t.placeText} ${hm(t.arriveAt, zone)} 약속"

/** SOON·GO·LATE 알림. 경로가 있는 Trip에만 쓴다. */
fun departureNotice(t: Trip, kind: NoticeKind, now: Long, bufferMin: Int, zone: ZoneId): DepartureNotice {
    val route = requireNotNull(t.route)
    val title = when (kind) {
        NoticeKind.SOON -> "${hm(leaveAt(t, bufferMin)!!, zone)}에 나가면 돼"
        NoticeKind.GO -> "지금 나가면 돼"
        else -> lateText(now, route.minutes, t.arriveAt)
    }
    val parts = listOf(appointment(t, zone), "${route.minutes}분", route.lines.joinToString(" → ")).filter { it.isNotEmpty() }
    return DepartureNotice(t.key, kind, title, parts.joinToString(" · ") + if (t.stale) " · 이전 계산 기준" else "", t.to, t.placeName)
}

internal fun failedNotice(t: Trip, reason: String, zone: ZoneId) =
    DepartureNotice(t.key, NoticeKind.FAILED, "출발 시각을 못 구했어", "${appointment(t, zone)} · $reason", t.to, t.placeName)

fun unknownPlaceNotice(t: Trip): DepartureNotice {
    val last = t.placeText.last()
    val josa = if (last in '가'..'힣' && (last - '가') % 28 != 0) "이" else "가"
    return DepartureNotice(t.key, NoticeKind.UNKNOWN_PLACE, "'${t.placeText}'$josa 어딘지 모르겠어", "정확한 장소를 알려줘", null, null)
}

private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** 네이버지도 앱의 대중교통 길찾기(출발지는 현재 위치). */
fun directionsAppUrl(to: GeoPoint, name: String): String =
    "nmap://route/public?dlat=${to.lat}&dlng=${to.lng}&dname=${enc(name)}&appname=dev.eve.assistant"

fun directionsWebUrl(name: String): String = "https://map.naver.com/p/search/${enc(name)}"
