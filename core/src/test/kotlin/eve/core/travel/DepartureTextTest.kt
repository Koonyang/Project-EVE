package eve.core.travel

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class DepartureTextTest {
    private val trip = Trip("k", "치과", "강남역", at(15), placeName = "강남역", to = GANGNAM, route = TransitRoute(42, 0, listOf("수도권2호선")))

    @Test fun titles() {
        fun t(kind: NoticeKind, now: Long = at(14, 8)) = departureNotice(trip, kind, now, 10, SEOUL).title
        assertEquals("14:08에 나가면 돼", t(NoticeKind.SOON))
        assertEquals("지금 나가면 돼", t(NoticeKind.GO))
        assertEquals("지금 바로 나가야 해", t(NoticeKind.LATE, at(14, 18)))
        assertEquals("지금 나가도 1분 늦어", t(NoticeKind.LATE, at(14, 18) + 1))
    }

    @Test fun reasons() = assertEquals(
        listOf("TMAP 키를 확인해 줘", "오늘 길찾기 조회를 다 썼어", "인터넷 연결이 안 됐어", "대중교통 경로가 없어", "길찾기 서버 오류"),
        TravelError.entries.map(::routeReason))

    @Test fun unknownPlaceParticle() {
        assertEquals("'본사'가 어딘지 모르겠어" to "정확한 장소를 알려줘", unknownPlaceNotice(trip.copy(placeText = "본사")).let { it.title to it.text })
        assertEquals("'강남역'이 어딘지 모르겠어", unknownPlaceNotice(trip).title)
    }

    @Test fun directionLinks() {
        assertEquals("nmap://route/public?dlat=37.4979&dlng=127.0276&dname=%EA%B0%95%EB%82%A8%20%EC%97%AD&appname=dev.eve.assistant", directionsAppUrl(GANGNAM, "강남 역"))
        assertEquals("https://map.naver.com/p/search/%EA%B0%95%EB%82%A8%20%EC%97%AD", directionsWebUrl("강남 역"))
    }

    @Test fun noLinesNoDangling() = assertEquals("강남역 15:00 약속 · 42분",
        departureNotice(trip.copy(route = TransitRoute(42, 0, emptyList())), NoticeKind.SOON, at(14), 10, SEOUL).text)
}
