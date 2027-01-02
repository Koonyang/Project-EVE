package eve.core.travel

import eve.core.EveJson
import eve.core.ride.RideLeg
import eve.core.ride.RideStop
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val DTTM = DateTimeFormatter.ofPattern("yyyyMMddHHmm")

/** TMAP 대중교통(SK open API). 응답 형식은 실제 키로 확인 전이라 모르는 필드는 무시하고 꼭 필요한 것만 읽는다. */
class TmapTransit(
    private val http: OkHttpClient,
    private val key: String,
    private val base: String = "https://apis.openapi.sk.com",
    private val zone: ZoneId = ZoneId.systemDefault(),
) : TransitRouter {
    @Serializable private data class Reply(val metaData: Meta? = null, val result: Status? = null)
    @Serializable private data class Status(val status: Int? = null)
    @Serializable private data class Meta(val plan: Plan? = null)
    @Serializable private data class Plan(val itineraries: List<Itinerary> = emptyList())
    @Serializable private data class Itinerary(val totalTime: Int? = null, val transferCount: Int = 0, val legs: List<Leg> = emptyList())
    @Serializable private data class Leg(
        val mode: String = "", val route: String? = null, val sectionTime: Int? = null, val passStopList: PassStops? = null,
    )
    /** 어떤 응답은 이름이 stations라고 한다. */
    @Serializable private data class PassStops(val stationList: List<Station>? = null, val stations: List<Station>? = null)
    @Serializable private data class Station(val stationName: String? = null, val lat: JsonPrimitive? = null, val lon: JsonPrimitive? = null)

    override suspend fun route(from: GeoPoint, to: GeoPoint, departAt: Long?): TransitRoute = routes(from, to, departAt, 1).first()

    override suspend fun routes(from: GeoPoint, to: GeoPoint, departAt: Long?, count: Int): List<TransitRoute> = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("startX", from.lng.toString()); put("startY", from.lat.toString())
            put("endX", to.lng.toString()); put("endY", to.lat.toString())
            put("count", count); put("lang", 0); put("format", "json")
            departAt?.let { put("searchDttm", Instant.ofEpochMilli(it).atZone(zone).format(DTTM)) }
        }.toString().toRequestBody("application/json".toMediaType())
        val text = fetch(http, Request.Builder().url("$base/transit/routes").header("appKey", key).post(body).build())
        val reply = runCatching { EveJson.decodeFromString(Reply.serializer(), text) }.getOrNull()
            ?: throw TravelException(TravelError.SERVER)
        val plan = reply.metaData?.plan
        if (plan == null) throw TravelException(if (reply.result != null) TravelError.NO_ROUTE else TravelError.SERVER)
        if (plan.itineraries.isEmpty()) throw TravelException(TravelError.NO_ROUTE)
        plan.itineraries.mapNotNull(::read).ifEmpty { throw TravelException(TravelError.SERVER) }
    }

    private fun read(i: Itinerary): TransitRoute? {
        val sec = i.totalTime?.takeIf { it > 0 } ?: return null
        val rides = i.legs.filter { it.mode != "WALK" }
        return TransitRoute((sec + 59) / 60, i.transferCount, rides.mapNotNull { it.route?.takeIf(String::isNotBlank) }).apply {
            legs = rides.map { l ->
                val stops = l.passStopList?.run { stationList ?: stations }.orEmpty().mapNotNull { s ->
                    val lat = s.lat?.doubleOrNull; val lon = s.lon?.doubleOrNull
                    if (s.stationName.isNullOrBlank() || lat == null || lon == null) null else RideStop(s.stationName, GeoPoint(lat, lon))
                }
                RideLeg(l.route.orEmpty(), l.mode == "SUBWAY", stops, l.sectionTime ?: 0)
            }.takeIf { all -> all.all { it.stops.size >= 2 } }.orEmpty() // 한 구간이라도 모르면 정거장 수를 셀 수 없다
        }
    }
}
