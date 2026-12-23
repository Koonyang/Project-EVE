package eve.core.travel

import eve.core.EveJson
import eve.core.calendar.ref
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class DepartureBookTest {
    private val now = at(9)

    @Test fun leadIsThreeHoursOrLongerWhenFar() {
        assertEquals(3 * 3600_000L, leadFor(10_000.0))
        assertEquals(9.125, leadFor(325_000.0) / 3600_000.0, 0.01)
    }

    @Test fun skipsEventsWithoutARealPlace() {
        val b = DepartureBook().mergeCalendar(listOf(
            event(id = 1, allDay = true), event(id = 2, place = null), event(id = 3, place = "https://zoom.us/j/1"),
            event(id = 4, begin = at(8)), event(id = 5),
        ), now)
        assertEquals(listOf(event(id = 5).ref), b.trips.map { it.key })
    }

    @Test fun sameEventInTwoCalendarsCountsOnce() =
        assertEquals(1, DepartureBook().mergeCalendar(listOf(event(id = 1), event(id = 2)), now).trips.size)

    @Test fun mergeKeepsProgressUnlessPlaceChanges() {
        val done = DepartureBook().mergeCalendar(listOf(event()), now).let { b ->
            b.copy(trips = b.trips.map { it.copy(to = GANGNAM, stage = TripStage.WARNED) })
        }
        val renamed = done.mergeCalendar(listOf(event(title = "치과 예약")), now).trips.single()
        assertEquals("치과 예약" to TripStage.WARNED, renamed.title to renamed.stage)
        val moved = done.mergeCalendar(listOf(event(place = "서울역")), now).trips.single()
        assertEquals(Trip(event().ref, "치과", "서울역", at(15)), moved)
        assertEquals(emptyList(), done.mergeCalendar(emptyList(), now).trips)
    }

    @Test fun voiceTripSurvivesMergeUntilArrival() {
        val b = DepartureBook(listOf(Trip("voice:1", null, "서울역", at(12), voice = true)))
        assertEquals(1, b.mergeCalendar(emptyList(), now).trips.size)
        assertEquals(0, b.mergeCalendar(emptyList(), at(12)).trips.size)
    }

    @Test fun quotaResetsEachDay() {
        val b = DepartureBook().spend("2026-12-23").spend("2026-12-23")
        assertEquals(2, b.used("2026-12-23"))
        assertEquals(0, b.used("2026-12-24"))
        assertEquals(1, b.spend("2026-12-24").used("2026-12-24"))
    }

    @Test fun bookRoundTrip() {
        val b = DepartureBook(listOf(Trip("k", "치과", "강남역", at(15), placeName = "강남역", to = GANGNAM,
            route = TransitRoute(42, 1, listOf("a")), stage = TripStage.FINAL, retryAt = 5)), "2026-12-23", 3)
        val json = EveJson.encodeToString(DepartureBook.serializer(), b)
        assertEquals(b, EveJson.decodeFromString(DepartureBook.serializer(), json))
    }

    @Test fun onlineMeetingIsNotATrip() = assertTrue(DepartureBook().mergeCalendar(listOf(event(place = "Zoom")), now).trips.isEmpty())

    @Test fun declinedAndHiddenEventsAreSkipped() = assertEquals(emptyList(),
        DepartureBook().mergeCalendar(listOf(event(id = 1).copy(declined = true), event(id = 2, begin = at(16)).copy(hidden = true)), now).trips)

    @Test fun wakeAfterFailureKeepsEarlierAlarm() {
        val due = Trip("a", null, "x", at(15), to = GANGNAM, leadKnown = true)
        val soon = due.copy(key = "b", route = TransitRoute(42, 0, emptyList()), stage = TripStage.WARNED)
        assertEquals(at(14, 8), DepartureBook(listOf(due, soon)).wakeAfterFailure(at(14, 3), 10))
        assertEquals(at(14, 13), DepartureBook(listOf(due)).wakeAfterFailure(at(14, 3), 10))
        assertEquals(at(14, 13), DepartureBook().wakeAfterFailure(at(14, 3), 10))
    }
}
