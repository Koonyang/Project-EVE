package eve.core.travel

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.Test

class TmapPlacesTest {
    private lateinit var server: MockWebServer
    private lateinit var places: TmapPlaces

    @BeforeTest fun up() {
        server = MockWebServer().also { it.start() }
        places = TmapPlaces(OkHttpClient(), "k1", server.url("/").toString().trimEnd('/'))
    }

    @AfterTest fun down() = server.shutdown()

    private fun reply(vararg poi: String) =
        server.enqueue(MockResponse().setBody("""{"searchPoiInfo":{"totalCount":"9","pois":{"poi":[${poi.joinToString(",")}]}}}"""))

    @Test fun request() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(emptyList(), places.find("강남"))
        val r = server.takeRequest()
        assertEquals("/tmap/pois?version=1&searchKeyword=%EA%B0%95%EB%82%A8&resCoordType=WGS84GEO&count=5", r.path)
        assertEquals("k1", r.getHeader("appKey"))
    }

    @Test fun parses() = runTest {
        reply(
            """{"id":"1","name":"강남역[2호선]","noorLat":"37.4979","noorLon":"127.0276","upperAddrName":"서울","middleAddrName":"강남구","lowerAddrName":"역삼동",
                "newAddressList":{"newAddress":[{"fullAddressRoad":"서울 강남구 강남대로 396"}]}}""",
            """{"name":"강남면옥","frontLat":"37.5","frontLon":"127.03","upperAddrName":"서울","middleAddrName":"강남구"}""",
            """{"name":"좌표 없음"}""", """{"name":"엉뚱한 좌표","noorLat":"4500000","noorLon":"14100000"}""",
        )
        assertEquals(
            listOf(
                Place("강남역", "서울 강남구 강남대로 396", GeoPoint(37.4979, 127.0276)),
                Place("강남면옥", "서울 강남구", GeoPoint(37.5, 127.03)),
            ), places.find("강남"))
    }

    @Test fun errors() = runTest {
        for ((code, want) in listOf(401 to TravelError.KEY, 403 to TravelError.KEY, 429 to TravelError.QUOTA, 500 to TravelError.SERVER)) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals(want, assertFailsWith<TravelException> { places.find("q") }.error)
        }
        for (bad in listOf("<html>", """{"error":{}}""")) {
            server.enqueue(MockResponse().setBody(bad))
            assertEquals(TravelError.SERVER, assertFailsWith<TravelException> { places.find("q") }.error)
        }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertEquals(TravelError.NETWORK, assertFailsWith<TravelException> { places.find("q") }.error)
    }
}
