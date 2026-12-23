package eve.core.travel

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.Test

class NaverPlacesTest {
    private lateinit var server: MockWebServer
    private lateinit var places: NaverPlaces

    @BeforeTest fun up() {
        server = MockWebServer().also { it.start() }
        places = NaverPlaces(OkHttpClient(), "id1", "sec1", server.url("/v1/search").toString())
    }

    @AfterTest fun down() = server.shutdown()

    private fun item(x: String, y: String, road: String = "", name: String = "<b>강남</b>역") =
        """{"title":"$name","address":"서울 역삼동","roadAddress":"$road","mapx":"$x","mapy":"$y"}"""

    private fun reply(vararg items: String) = server.enqueue(MockResponse().setBody("""{"items":[${items.joinToString(",")}]}"""))

    @Test fun request() = runTest {
        reply()
        assertEquals(emptyList(), places.find("강남"))
        val r = server.takeRequest()
        assertEquals("/v1/search/local.json?query=%EA%B0%95%EB%82%A8&display=5", r.path)
        assertEquals("id1", r.getHeader("X-Naver-Client-Id"))
        assertEquals("sec1", r.getHeader("X-Naver-Client-Secret"))
    }

    @Test fun parses() = runTest {
        reply(item("1270276210", "374979526", "서울 강남대로 396"), item("127.02", "37.49"), item("300000", "550000"), item("", ""))
        assertEquals(
            listOf(
                Place("강남역", "서울 강남대로 396", GeoPoint(37.4979526, 127.027621)),
                Place("강남역", "서울 역삼동", GeoPoint(37.49, 127.02)),
            ), places.find("강남역"))
    }

    @Test fun errors() = runTest {
        for ((code, want) in listOf(401 to TravelError.KEY, 429 to TravelError.QUOTA, 500 to TravelError.SERVER)) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals(want, assertFailsWith<TravelException> { places.find("q") }.error)
        }
        server.enqueue(MockResponse().setBody("<html>"))
        assertEquals(TravelError.SERVER, assertFailsWith<TravelException> { places.find("q") }.error)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertEquals(TravelError.NETWORK, assertFailsWith<TravelException> { places.find("q") }.error)
        assertTrue(server.requestCount >= 5)
    }
}
