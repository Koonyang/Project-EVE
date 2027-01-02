package eve.core.brief

import eve.core.travel.GeoPoint
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class OpenMeteoTest {
    private val now = LocalDateTime.of(2027, 1, 2, 7, 30)

    private fun json(code: (Int) -> Int, chance: (Int) -> Int? = { 90 }) = (0..23).let { h ->
        """{"latitude":37.5,"daily":{"time":["2027-01-02"],"temperature_2m_max":[9.4],"temperature_2m_min":[-2.6]},"hourly":{""" +
            """"time":[${h.joinToString { "\"2027-01-02T%02d:00\"".format(it) }}],"weather_code":[${h.joinToString { "${code(it)}" }}],""" +
            """"precipitation_probability":[${h.joinToString { "${chance(it)}" }}]}}"""
    }

    private fun sky(chance: (Int) -> Int? = { 90 }, code: (Int) -> Int) = OpenMeteo.read(json(code, chance), now)!!.sky

    @Test fun readsTodayFromNowOn() {
        assertEquals(Weather(-3, 9, "맑음", false), OpenMeteo.read(json({ 0 }), now))
        assertEquals(Weather(-3, 9, "오후에 비", true), OpenMeteo.read(json({ if (it in 14..16) 61 else 3 }), now))
        assertEquals("저녁에 눈", sky { if (it >= 20) 73 else 3 })
        assertEquals("지금 비", sky { if (it == 7) 80 else 3 })
        assertEquals("흐림", sky { if (it < 6) 61 else 3 })
        assertEquals("흐림", sky({ 20 }) { if (it == 14) 61 else 3 })
        assertEquals("오후에 비", sky({ null }) { if (it == 14) 61 else 3 })
    }

    @Test fun brokenAnswersGiveNothing() {
        assertNull(OpenMeteo.read("{}", now))
        assertNull(OpenMeteo.read("<html>", now))
        assertNull(OpenMeteo.read(json({ 0 }), now.plusDays(1)), "어제 예보를 오늘 것이라 하지 않는다")
    }

    @Test fun sendsOnlyARoughPlace() = MockWebServer().use { server ->
        server.enqueue(MockResponse().setBody(json({ 0 })))
        server.enqueue(MockResponse().setResponseCode(500))
        server.start()
        val api = OpenMeteo(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        runBlocking {
            assertEquals("맑음", api.today(GeoPoint(37.566535, 126.977969), now)?.sky)
            val url = server.takeRequest().requestUrl!!
            assertEquals("37.57" to "126.98", url.queryParameter("latitude") to url.queryParameter("longitude"))
            assertNull(api.today(GeoPoint(37.5, 127.0), now))
        }
    }
}
