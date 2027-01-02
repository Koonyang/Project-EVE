package eve.core.brief

import eve.core.EveJson
import eve.core.travel.GeoPoint
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** 오늘 날씨. [sky]는 남은 시간에 가장 눈여겨볼 것: "맑음", "오후에 비". */
data class Weather(val low: Int, val high: Int, val sky: String, val umbrella: Boolean)

/** Open-Meteo 예보(키 없음). 좌표는 약 1km 단위로 줄여 보낸다. */
class OpenMeteo(private val http: OkHttpClient, private val base: String = "https://api.open-meteo.com") {
    @Serializable private data class Reply(val daily: Daily? = null, val hourly: Hourly? = null)
    @Serializable private data class Daily(val temperature_2m_max: List<Double?> = emptyList(), val temperature_2m_min: List<Double?> = emptyList())
    @Serializable private data class Hourly(
        val time: List<String> = emptyList(), val weather_code: List<Int?> = emptyList(), val precipitation_probability: List<Int?> = emptyList(),
    )

    /** 못 가져오면 null. */
    suspend fun today(at: GeoPoint, now: LocalDateTime): Weather? = withContext(Dispatchers.IO) {
        fun coarse(v: Double) = String.format(Locale.ROOT, "%.2f", v)
        val url = "$base/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", coarse(at.lat)).addQueryParameter("longitude", coarse(at.lng))
            .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min")
            .addQueryParameter("hourly", "weather_code,precipitation_probability")
            .addQueryParameter("timezone", "auto").addQueryParameter("forecast_days", "1").build()
        runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) read(r.body!!.string(), now) else null }
        }.getOrNull()
    }

    companion object {
        private const val LIKELY = 50

        internal fun read(json: String, now: LocalDateTime): Weather? {
            val reply = runCatching { EveJson.decodeFromString(Reply.serializer(), json) }.getOrNull() ?: return null
            val low = reply.daily?.temperature_2m_min?.firstOrNull() ?: return null
            val high = reply.daily.temperature_2m_max.firstOrNull() ?: return null
            val hours = reply.hourly?.let { h ->
                h.time.mapIndexedNotNull { i, t ->
                    val at = runCatching { LocalDateTime.parse(t) }.getOrNull()
                    val code = h.weather_code.getOrNull(i)
                    if (at == null || code == null || !isToday(at, now.toLocalDate()) || at.hour < now.hour) null
                    else Hour(at.hour, code, h.precipitation_probability.getOrNull(i))
                }
            }.orEmpty().ifEmpty { return null }
            val wet = hours.firstOrNull { it.code >= WET && (it.chance ?: 100) >= LIKELY }
            val sky = if (wet == null) dry(hours) else (if (wet.hour == now.hour) "지금 " else part(wet.hour) + "에 ") + if (wet.code in SNOW) "눈" else "비"
            return Weather(low.roundToInt(), high.roundToInt(), sky, umbrella = wet != null)
        }

        private class Hour(val hour: Int, val code: Int, val chance: Int?)

        private fun isToday(at: LocalDateTime, today: LocalDate) = at.toLocalDate() == today

        // WMO 날씨 번호: 0~1 맑음, 2 구름 조금, 3 흐림, 45·48 안개, 51부터 비·눈.
        private const val WET = 51
        private val SNOW = setOf(71, 73, 75, 77, 85, 86)

        /** 비 올 것 같지 않을 때: 남은 시간 동안 가장 오래 이어지는 하늘. */
        private fun dry(hours: List<Hour>): String =
            hours.map { h -> when { h.code <= 1 -> "맑음"; h.code == 2 -> "구름 조금"; h.code == 45 || h.code == 48 -> "안개"; else -> "흐림" } }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key

        private fun part(hour: Int) = when { hour < 6 -> "새벽"; hour < 12 -> "오전"; hour < 18 -> "오후"; else -> "저녁" }
    }
}
