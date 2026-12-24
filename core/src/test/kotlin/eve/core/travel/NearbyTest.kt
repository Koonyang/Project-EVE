package eve.core.travel

import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class NearbyTest {
    private val here = GeoPoint(37.5, 127.0)
    /** 북쪽으로 m미터. */
    private fun north(name: String, m: Double, address: String = "") = Place(name, address, GeoPoint(37.5 + m / 111_194.9, 127.0))
    private fun finder(block: (String) -> List<Place>) = object : NearbyFinder {
        override suspend fun around(query: String, center: GeoPoint) = block(query)
    }

    @Test fun nearestFirstWithWalkTime() = runTest {
        val r = nearbyPlaces(finder { listOf(north("먼정류장", 1500.0), north("시청앞", 300.0), north("시청앞", 120.0, "서울 중구"), north("아주 먼 곳", 3400.0)) }, here, "정류장")
        assertEquals(NearbyResult.Found("가까운 순(직선거리, 도보 시간은 어림): 시청앞(서울 중구) 120m, 걸어서 약 3분 / 먼정류장 1.5km, 걸어서 약 30분 / 아주 먼 곳 3.4km"), r)
    }

    @Test fun cleansQuery() {
        for (q in listOf("정류장", "제일 가까운 버스 정류장", "내 주변 버스정류소")) assertEquals("버스정류장", nearbyQuery(q))
        assertEquals("약국", nearbyQuery("근처 약국"))
        assertEquals("내과", nearbyQuery("내과"))
        assertEquals("근처", nearbyQuery("근처"))
    }

    @Test fun missed() = runTest {
        assertEquals(NearbyResult.Missed("현재 위치를 못 잡았어"), nearbyPlaces(finder { error("부르면 안 됨") }, null, "약국"))
        assertEquals(NearbyResult.Missed("근처에서 못 찾았어: 약국"), nearbyPlaces(finder { emptyList() }, here, "약국"))
        assertEquals(NearbyResult.Missed("인터넷 연결이 안 됐어"), nearbyPlaces(finder { throw TravelException(TravelError.NETWORK) }, here, "약국"))
    }
}
