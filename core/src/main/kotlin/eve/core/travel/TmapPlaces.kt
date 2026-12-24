package eve.core.travel

import eve.core.EveJson
import eve.core.web.await
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** TMAP 장소 통합 검색(SK open API). 응답은 실제 키로 확인 전이라 꼭 필요한 것만 읽고 나머지는 무시한다. */
class TmapPlaces(
    private val http: OkHttpClient,
    private val key: String,
    private val base: String = "https://apis.openapi.sk.com",
) : PlaceFinder, NearbyFinder {
    @Serializable private data class Reply(val searchPoiInfo: Info? = null)
    @Serializable private data class Info(val pois: Pois? = null)
    @Serializable private data class Pois(val poi: List<Poi> = emptyList())
    @Serializable private data class Poi(
        val name: String? = null,
        val noorLat: String? = null, val noorLon: String? = null,
        val frontLat: String? = null, val frontLon: String? = null,
        val upperAddrName: String? = null, val middleAddrName: String? = null, val lowerAddrName: String? = null,
        val newAddressList: Roads? = null,
    )
    @Serializable private data class Roads(val newAddress: List<Road> = emptyList())
    @Serializable private data class Road(val fullAddressRoad: String? = null)

    override suspend fun find(query: String): List<Place> = withContext(Dispatchers.IO) {
        val url = "$base/tmap/pois".toHttpUrl().newBuilder()
            .addQueryParameter("version", "1")
            .addQueryParameter("searchKeyword", query)
            .addQueryParameter("resCoordType", "WGS84GEO")
            .addQueryParameter("count", "5")
            .build()
        search(url)
    }

    /** 업종 이름이면 주변 검색을 먼저, 안 되면 이름 검색을 거리순으로. */
    override suspend fun around(query: String, center: GeoPoint): List<Place> = withContext(Dispatchers.IO) {
        fun url(path: String, vararg extra: Pair<String, String>) = "$base$path".toHttpUrl().newBuilder().apply {
            addQueryParameter("version", "1")
            extra.forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("centerLon", center.lng.toString())
            addQueryParameter("centerLat", center.lat.toString())
            addQueryParameter("radius", AROUND_KM)
            addQueryParameter("reqCoordType", "WGS84GEO")
            addQueryParameter("resCoordType", "WGS84GEO")
            addQueryParameter("count", "20")
        }.build()
        val byKind = if (query !in KINDS) emptyList() else try {
            search(url("/tmap/pois/search/around", "categories" to query))
        } catch (e: TravelException) {
            if (e.error != TravelError.SERVER) throw e
            emptyList() // 모르는 업종이면 이름으로 찾는다
        }
        byKind.ifEmpty { search(url("/tmap/pois", "searchKeyword" to query, "searchtypCd" to "R")) }
            .filter { distanceMeters(center, it.point) <= AROUND_M }
    }

    private suspend fun search(url: HttpUrl): List<Place> {
        val text = fetch(http, Request.Builder().url(url).header("appKey", key).header("Accept", "application/json").build())
        if (text.isBlank()) return emptyList() // 결과가 없으면 204
        val reply = runCatching { EveJson.decodeFromString(Reply.serializer(), text) }.getOrNull()
        val info = reply?.searchPoiInfo ?: throw TravelException(TravelError.SERVER)
        return info.pois?.poi.orEmpty().mapNotNull(::toPlace)
    }

    private fun toPlace(p: Poi): Place? {
        val name = p.name?.replace(LINE, "")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val at = point(p.noorLat, p.noorLon) ?: point(p.frontLat, p.frontLon) ?: return null
        val road = p.newAddressList?.newAddress?.firstOrNull()?.fullAddressRoad?.trim()?.takeIf { it.isNotEmpty() }
        return Place(name, road ?: listOfNotNull(p.upperAddrName, p.middleAddrName, p.lowerAddrName).filter { it.isNotBlank() }.joinToString(" "), at)
    }

    private fun point(lat: String?, lng: String?): GeoPoint? {
        val y = lat?.toDoubleOrNull() ?: return null
        val x = lng?.toDoubleOrNull() ?: return null
        return GeoPoint(y, x).takeIf { y in 33.0..39.0 && x in 124.0..132.0 }
    }

    private companion object {
        const val AROUND_KM = "3"
        /** 반경을 무시하고 온 먼 결과는 버린다. */
        const val AROUND_M = 3_500.0
        val KINDS = setOf("버스정류장", "지하철", "편의점", "약국", "병원", "은행", "주유소", "주차장", "카페", "마트", "화장실")
        /** "강남역[2호선]"처럼 이름 끝에 붙는 노선 표시. */
        val LINE = Regex("\\[[^\\]]*\\]$")
    }
}

/** 성공한 응답 본문. 실패는 TravelException으로. */
internal suspend fun fetch(http: OkHttpClient, req: Request): String = try {
    http.newCall(req).await().use { r ->
        when {
            r.code == 401 || r.code == 403 -> throw TravelException(TravelError.KEY)
            r.code == 429 -> throw TravelException(TravelError.QUOTA)
            !r.isSuccessful -> throw TravelException(TravelError.SERVER)
        }
        r.body?.string().orEmpty()
    }
} catch (e: IOException) {
    throw TravelException(TravelError.NETWORK)
}
