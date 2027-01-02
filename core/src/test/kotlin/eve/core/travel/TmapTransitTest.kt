package eve.core.travel

import eve.core.EveJson
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.Test

class TmapTransitTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val from = GeoPoint(37.5, 127.1)
    private val to = GeoPoint(37.6, 126.9)
    private lateinit var server: MockWebServer
    private lateinit var tmap: TmapTransit

    @BeforeTest fun up() {
        server = MockWebServer().also { it.start() }
        tmap = TmapTransit(OkHttpClient(), "secret-key", server.url("").toString().trimEnd('/'), seoul)
    }

    @AfterTest fun down() = server.shutdown()

    private val ok = """{"metaData":{"extra":1,"plan":{"itineraries":[{"totalTime":2510,"transferCount":1,"fare":{},
        "legs":[{"mode":"WALK"},{"mode":"SUBWAY","route":"수도권2호선"},{"mode":"BUS","route":"간선:146"}]}]}}}"""

    @Test fun requestAndParse() = runTest {
        server.enqueue(MockResponse().setBody(ok))
        val at = LocalDateTime.of(2026, 12, 23, 14, 8).atZone(seoul).toInstant().toEpochMilli()
        assertEquals(TransitRoute(42, 1, listOf("수도권2호선", "간선:146")), tmap.route(from, to, at))
        val r = server.takeRequest()
        assertEquals("POST /transit/routes", "${r.method} ${r.path}")
        assertEquals("secret-key", r.getHeader("appKey"))
        val b = EveJson.parseToJsonElement(r.body.readUtf8()).jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(
            mapOf("startX" to "127.1", "startY" to "37.5", "endX" to "126.9", "endY" to "37.6",
                "count" to "1", "lang" to "0", "format" to "json", "searchDttm" to "202612231408"), b)
    }

    @Test fun readsStopsForRideWake() = runTest {
        fun body(key: String, stops: String) = """{"metaData":{"plan":{"itineraries":[{"totalTime":600,"legs":[{"mode":"WALK"},
            {"mode":"SUBWAY","route":"수도권2호선","sectionTime":240,"passStopList":{"$key":[$stops]}}]}]}}}"""
        val two = """{"index":0,"stationName":"역삼","lon":"127.0364","lat":"37.5006"},{"index":1,"stationName":"강남","lon":127.0276,"lat":37.4979}"""
        for (key in listOf("stationList", "stations")) {
            server.enqueue(MockResponse().setBody(body(key, two)))
            val leg = tmap.routes(from, to, null, 5).single().legs.single()
            assertEquals(listOf("역삼", "강남"), leg.stops.map { it.name })
            assertEquals(GeoPoint(37.4979, 127.0276), leg.stops.last().point)
            assertEquals(240, leg.pace)
            assertEquals("5", EveJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["count"]!!.jsonPrimitive.content)
        }
        server.enqueue(MockResponse().setBody(body("stationList", """{"stationName":"강남"}""")))
        assertEquals(emptyList(), tmap.route(from, to).legs, "좌표를 모르면 정거장을 세지 않는다")
    }

    @Test fun noDepartTimeOmitsField() = runTest {
        server.enqueue(MockResponse().setBody(ok))
        tmap.route(from, to)
        assertFalse("searchDttm" in server.takeRequest().body.readUtf8())
    }

    @Test fun errors() = runTest {
        suspend fun check(want: TravelError, r: MockResponse) {
            server.enqueue(r)
            val e = assertFailsWith<TravelException> { tmap.route(from, to) }
            assertEquals(want, e.error)
            listOf("127.1", "37.5", "secret").forEach { assertFalse(it in e.message.orEmpty()) }
        }
        check(TravelError.NO_ROUTE, MockResponse().setBody("""{"result":{"status":14,"message":"검색결과가 없습니다"}}"""))
        check(TravelError.NO_ROUTE, MockResponse().setBody("""{"metaData":{"plan":{"itineraries":[]}}}"""))
        check(TravelError.KEY, MockResponse().setResponseCode(401))
        check(TravelError.KEY, MockResponse().setResponseCode(403))
        check(TravelError.QUOTA, MockResponse().setResponseCode(429))
        check(TravelError.SERVER, MockResponse().setResponseCode(502))
        check(TravelError.SERVER, MockResponse().setBody("<html>"))
        check(TravelError.SERVER, MockResponse().setBody("""{"metaData":{"plan":{"itineraries":[{"legs":[]}]}}}"""))
        // OkHttp가 한 번 다시 시도하므로 하나 더 넣어 둔다(없으면 읽기 제한 10초를 다 기다린다)
        val cut = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        server.enqueue(cut)
        check(TravelError.NETWORK, cut)
    }
}
