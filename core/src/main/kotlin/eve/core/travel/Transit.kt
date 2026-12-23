package eve.core.travel

import kotlinx.serialization.Serializable

/** 대중교통 경로 하나. lines는 타는 순서대로(도보 제외). */
@Serializable
data class TransitRoute(val minutes: Int, val transfers: Int, val lines: List<String>)

/** 길찾기 소스. TMAP 말고 다른 곳을 붙일 때 이걸 구현한다. 실패는 TravelException. */
interface TransitRouter {
    suspend fun route(from: GeoPoint, to: GeoPoint, departAt: Long? = null): TransitRoute
}
