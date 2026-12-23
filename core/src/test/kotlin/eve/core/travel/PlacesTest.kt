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
                return if (query == "스타벅스 강남점") listOf(place("스타벅스 강남점")) else emptyList()
            }
        }
        assertEquals(PlacePick.Found(place("스타벅스 강남점")), finder.resolve("스타벅스 강남점, 서울특별시 강남구"))
        assertEquals(2, asked.size)
    }

    @Test fun online() {
        listOf("https://meet.google.com/x", "Zoom", "줌", "온라인", "화상회의", "Microsoft Teams 모임", "Google Meet")
            .forEach { assertTrue(isOnlinePlace(it), it) }
        listOf("줌바댄스 학원", "강남역", "Meeting Room 3").forEach { assertFalse(isOnlinePlace(it), it) }
    }
}
