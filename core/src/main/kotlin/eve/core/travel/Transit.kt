package eve.core.travel

import eve.core.ride.RideLeg
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** 대중교통 경로 하나. lines는 타는 순서대로(도보 제외). */
@Serializable
data class TransitRoute(val minutes: Int, val transfers: Int, val lines: List<String>) {
    /** 탈것마다의 정거장. 내릴 역 깨우기만 쓰고 출발 알림 예약에는 저장하지 않는다. 모르면 빈 목록. */
    @Transient var legs: List<RideLeg> = emptyList()
}

/** 길찾기 소스. TMAP 말고 다른 곳을 붙일 때 이걸 구현한다. 실패는 TravelException. */
interface TransitRouter {
    suspend fun route(from: GeoPoint, to: GeoPoint, departAt: Long? = null): TransitRoute

    /** 여러 경로를 한 번의 조회로. */
    suspend fun routes(from: GeoPoint, to: GeoPoint, departAt: Long?, count: Int): List<TransitRoute> = listOf(route(from, to, departAt))
}
