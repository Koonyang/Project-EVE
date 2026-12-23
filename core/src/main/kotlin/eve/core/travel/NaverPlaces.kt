package eve.core.travel

import eve.core.EveJson
import eve.core.web.WEB_UA
import eve.core.web.await
import eve.core.web.stripTags
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** 네이버 지역 검색으로 장소 이름을 좌표로 바꾼다. */
class NaverPlaces(
    private val http: OkHttpClient,
    private val id: String,
    private val secret: String,
    private val base: String = "https://openapi.naver.com/v1/search",
) : PlaceFinder {
    override suspend fun find(query: String): List<Place> = withContext(Dispatchers.IO) {
        val url = "$base/local.json".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("display", "5")
            .build()
        val body = fetch(http, Request.Builder().url(url)
            .header("X-Naver-Client-Id", id)
            .header("X-Naver-Client-Secret", secret)
            .header("User-Agent", WEB_UA)
            .build())
        val items = runCatching { EveJson.parseToJsonElement(body).jsonObject["items"]!!.jsonArray }.getOrNull()
            ?: throw TravelException(TravelError.SERVER)
        items.mapNotNull(::toPlace)
    }

    private fun toPlace(el: JsonElement): Place? {
        val o = el as? kotlinx.serialization.json.JsonObject ?: return null
        fun f(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
        val lng = degrees(f("mapx")) ?: return null
        val lat = degrees(f("mapy")) ?: return null
        if (lat !in 33.0..39.0 || lng !in 124.0..132.0) return null
        return Place(stripTags(f("title")), stripTags(f("roadAddress").ifBlank { f("address") }), GeoPoint(lat, lng))
    }

    /** 도 단위 또는 1천만 배 한 정수. */
    private fun degrees(s: String): Double? = s.toDoubleOrNull()?.let { if (abs(it) > 1000) it / 1e7 else it }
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
