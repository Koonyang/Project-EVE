package eve.core.travel

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class PlacesTest {
    private val gangnam = GeoPoint(37.4979, 127.0276)
    private fun place(name: String, dLat: Double = 0.0) = Place(name, "서울", GeoPoint(gangnam.lat + dLat, gangnam.lng))
    private val far = 0.045 // 약 5km

    @Test fun distance() {
        assertTrue(distanceMeters(gangnam, GeoPoint(37.5547, 126.9707)) in 7_500.0..8_500.0)
        assertEquals(0.0, distanceMeters(gangnam, gangnam), 0.01)
    }

    @Test fun pickExactName() = assertEquals(
        PlacePick.Found(place("강남역")), pickPlace("강남 역", listOf(place("강남역 스타벅스", far), place("강남역"))))

    @Test fun sameNameFarApartIsAmbiguous() {
        val two = listOf(place("시민회관"), place("시민회관", far))
        assertEquals(PlacePick.Ambiguous(two), pickPlace("시민회관", two))
    }

    @Test fun pickCluster() = assertEquals(
        PlacePick.Found(place("강남역 2호선")), pickPlace("강남역", listOf(place("강남역 2호선"), place("강남역 신분당선", 0.003))))

    @Test fun pickFarIsAmbiguous() {
        val two = listOf(place("스타벅스 A점"), place("스타벅스 B점", far))
        assertEquals(PlacePick.Ambiguous(two), pickPlace("스타벅스", two))
    }

    @Test fun pickNoneAndSingle() {
        assertEquals(PlacePick.None, pickPlace("x", emptyList()))
        assertEquals(PlacePick.Found(place("본사 사옥")), pickPlace("본사", listOf(place("본사 사옥"))))
    }

    @Test fun queries() {
        assertEquals(listOf("스타벅스 강남점, 서울특별시 강남구", "스타벅스 강남점"), placeQueries("스타벅스 강남점, 서울특별시 강남구"))
        assertEquals(listOf("코엑스 (3층 B홀)", "코엑스"), placeQueries(" 코엑스 (3층 B홀) "))
        assertEquals(listOf("강남역"), placeQueries("강남역"))
    }

    @Test fun resolveFallsBackToName() = runTest {
        val asked = mutableListOf<String>()
        val finder = object : PlaceFinder {
            override suspend fun find(query: String): List<Place> {
                asked += query
                return if (query == "스타벅스 강남점") listOf(place("스타벅스 강남점").copy(address = "서울특별시 강남구 역삼동")) else emptyList()
            }
        }
        assertEquals("스타벅스 강남점", (finder.resolve("스타벅스 강남점, 서울특별시 강남구") as PlacePick.Found).place.name)
        assertEquals(2, asked.size)
    }

    @Test fun online() {
        listOf("https://meet.google.com/x", "Zoom", "줌", "온라인", "화상회의", "Microsoft Teams 모임", "Google Meet")
            .forEach { assertTrue(isOnlinePlace(it), it) }
        listOf("줌바댄스 학원", "강남역", "Meeting Room 3").forEach { assertFalse(isOnlinePlace(it), it) }
    }

    private fun finder(vararg m: Pair<String, List<Place>>) = object : PlaceFinder {
        override suspend fun find(query: String) = m.toMap()[query].orEmpty()
    }

    @Test fun exactNameWinsInsideFullAddressResults() = runTest {
        val hit = place("스타벅스 강남점").copy(address = "서울특별시 강남구 역삼동")
        val other = place("스타벅스 역삼점", far).copy(address = "서울특별시 강남구 역삼동")
        val f = finder("스타벅스 강남점, 서울특별시 강남구 강남대로 390" to listOf(other, hit))
        assertEquals(PlacePick.Found(hit), f.resolve("스타벅스 강남점, 서울특별시 강남구 강남대로 390"))
    }

    @Test fun ambiguousFullQueryStillTriesTheName() = runTest {
        val hit = place("본점").copy(address = "서울 중구 을지로")
        val f = finder("본점, 서울 중구" to listOf(place("A").copy(address = "서울 중구"), place("B", far).copy(address = "서울 중구")), "본점" to listOf(hit))
        assertEquals(PlacePick.Found(hit), f.resolve("본점, 서울 중구"))
    }

    @Test fun sameNameInAnotherCityIsNotPicked() = runTest {
        val seoul = place("김밥천국").copy(address = "서울특별시 중구 명동")
        val f = finder("김밥천국" to listOf(seoul))
        assertEquals(PlacePick.Ambiguous(listOf(seoul)), f.resolve("김밥천국, 부산 해운대구 우동"))
        assertEquals(PlacePick.Ambiguous(listOf(seoul)), f.resolve("김밥천국, 부산광역시 중구"))
        assertEquals(PlacePick.Found(seoul), f.resolve("김밥천국, 대한민국 서울특별시 중구"))
        assertEquals(PlacePick.Found(seoul), f.resolve("김밥천국, 2층 비상구 옆"))
    }
}
