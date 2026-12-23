package eve.core.travel

import eve.core.EveJson
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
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
    @Serializable private data class Leg(val mode: String = "", val route: String? = null)

    override suspend fun route(from: GeoPoint, to: GeoPoint, departAt: Long?): TransitRoute = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("startX", from.lng.toString()); put("startY", from.lat.toString())
            put("endX", to.lng.toString()); put("endY", to.lat.toString())
            put("count", 1); put("lang", 0); put("format", "json")
            departAt?.let { put("searchDttm", Instant.ofEpochMilli(it).atZone(zone).format(DTTM)) }
        }.toString().toRequestBody("application/json".toMediaType())
        val text = fetch(http, Request.Builder().url("$base/transit/routes").header("appKey", key).post(body).build())
        val reply = runCatching { EveJson.decodeFromString(Reply.serializer(), text) }.getOrNull()
            ?: throw TravelException(TravelError.SERVER)
        val plan = reply.metaData?.plan
        if (plan == null) throw TravelException(if (reply.result != null) TravelError.NO_ROUTE else TravelError.SERVER)
        val best = plan.itineraries.firstOrNull() ?: throw TravelException(TravelError.NO_ROUTE)
        val sec = best.totalTime?.takeIf { it > 0 } ?: throw TravelException(TravelError.SERVER)
        TransitRoute((sec + 59) / 60, best.transferCount, best.legs.filter { it.mode != "WALK" }.mapNotNull { it.route?.takeIf(String::isNotBlank) })
    }
}
