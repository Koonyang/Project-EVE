package eve.core.travel

import eve.core.calendar.ref
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class DepartureEngineTest {
    private val p = FakePorts()
    private fun fail(e: TravelError): () -> TransitRoute = { throw TravelException(e) }

    @Test fun happyPath() = runTest {
        assertEquals(at(12), p.tickAt(at(9)))
        assertEquals(0, p.departs.size)
        assertEquals(at(13, 48), p.tickAt(at(12)))
        assertEquals(at(13, 58), p.tickAt(at(13, 48)))
        assertEquals(at(14, 8), p.tickAt(at(13, 58)))
        assertNull(p.tickAt(at(14, 8)))
        assertEquals(listOf<Long?>(at(14), at(14, 8)), p.departs)
        assertEquals(listOf(NoticeKind.SOON, NoticeKind.GO), p.kinds)
        assertEquals("14:08에 나가면 돼", p.notices[0].title)
        assertEquals("강남역 15:00 약속 · 42분 · 수도권2호선", p.notices[0].text)
    }

    @Test fun slightlyLateAlarmStillWarns() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48)); p.tickAt(at(13, 58) + 30_000)
        assertEquals(listOf(NoticeKind.SOON), p.kinds)
    }

    @Test fun farPlaceStartsEarlier() = runTest {
        p.here = GeoPoint(35.115, 129.041) // 부산역
        val next = p.tickAt(at(1))!!
        assertTrue(next in at(4)..at(7), "$next")
        p.tickAt(next)
        assertTrue(p.departs.single()!! < at(8))
    }

    @Test fun addedLateButStillOnTime() = runTest {
        p.tickAt(at(14, 15))
        assertEquals(1, p.departs.size)
        assertEquals("지금 바로 나가야 해", p.notices.single().title)
    }

    @Test fun addedTooLate() = runTest {
        p.tickAt(at(14, 30))
        assertEquals("지금 나가도 12분 늦어", p.notices.single().title)
        assertEquals(NoticeKind.LATE, p.notices.single().kind)
    }

    @Test fun lateAlarm() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48)); p.tickAt(at(13, 58)); p.tickAt(at(14, 20))
        assertEquals("지금 나가도 2분 늦어", p.notices.last().title)
    }

    @Test fun timeChanged() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48))
        p.events = listOf(event(begin = at(18)))
        assertEquals(at(15), p.tickAt(at(13, 58)))
        assertEquals(emptyList(), p.kinds)
        p.tickAt(at(15))
        assertEquals(3, p.departs.size)
    }

    @Test fun placeChanged() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48))
        p.events = listOf(event(place = "서울숲"))
        p.tickAt(at(13, 50))
        assertEquals(3, p.departs.size)
        p.tickAt(at(13, 58))
        assertTrue("서울숲" in p.notices.single().text)
    }

    @Test fun deleted() = runTest {
        p.tickAt(at(12))
        p.events = emptyList()
        assertNull(p.tickAt(at(13, 48)))
        assertEquals(1, p.departs.size)
    }

    @Test fun alreadyNear() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48))
        p.here = GeoPoint(GANGNAM.lat + 0.0027, GANGNAM.lng)
        assertNull(p.tickAt(at(13, 58)))
        assertEquals(emptyList(), p.kinds)
    }

    @Test fun noLocationAtNoticeStillNotifies() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48)); p.here = null; p.tickAt(at(13, 58))
        assertEquals(listOf(NoticeKind.SOON), p.kinds)
    }

    @Test fun secondFailureUsesFirstResult() = runTest {
        p.tickAt(at(12)); p.answer = fail(TravelError.QUOTA); p.tickAt(at(13, 48)); p.tickAt(at(13, 58))
        assertTrue(p.notices.single().text.endsWith(" · 이전 계산 기준"))
    }

    @Test fun networkRetriesOnceThenTellsOnce() = runTest {
        p.answer = fail(TravelError.NETWORK)
        assertEquals(at(12, 10), p.tickAt(at(12)))
        assertEquals(emptyList(), p.kinds)
        p.tickAt(at(12, 10))
        repeat(5) { p.tickAt(at(12, 20 + it)) }
        assertEquals(2, p.departs.size)
        assertEquals(listOf(NoticeKind.FAILED), p.kinds)
        assertEquals("강남역 15:00 약속 · 인터넷 연결이 안 됐어", p.notices.single().text)
    }

    @Test fun otherFailureTellsAtOnce() = runTest {
        p.answer = fail(TravelError.NO_ROUTE)
        repeat(3) { p.tickAt(at(12, it)) }
        assertEquals(1, p.departs.size)
        assertEquals("강남역 15:00 약속 · 대중교통 경로가 없어", p.notices.single().text)
    }

    @Test fun quotaBlocksUntilNextDay() = runTest {
        p.book = DepartureBook(quotaDay = "2026-12-23", quotaUsed = 10)
        p.tickAt(at(12))
        assertEquals(0, p.departs.size)
        assertEquals("강남역 15:00 약속 · 오늘 길찾기 조회를 다 썼어", p.notices.single().text)
        p.events = listOf(event(begin = at(15, day = 24)))
        p.tickAt(at(12, day = 24))
        assertEquals(1, p.departs.size)
    }

    @Test fun ambiguousAskedOnce() = runTest {
        p.events = listOf(event(place = "본사"))
        p.found = { listOf(Place("본사 A", "a", GANGNAM), Place("본사 B", "b", HOME)) }
        repeat(3) { p.tickAt(at(9, it)) }
        assertEquals(1, p.placeCalls)
        assertEquals("'본사'가 어딘지 모르겠어", p.notices.single().title)
    }

    @Test fun placeLookupOfflineRetriesQuietly() = runTest {
        p.found = { throw TravelException(TravelError.NETWORK) }
        assertEquals(at(9, 30), p.tickAt(at(9)))
        p.found = { listOf(Place("강남역", "", GANGNAM)) }
        assertEquals(at(12), p.tickAt(at(9, 30)))
        assertEquals(emptyList(), p.kinds)
    }

    @Test fun placeLookupKeyErrorNamesTmapProduct() = runTest {
        p.found = { throw TravelException(TravelError.KEY) }
        p.tickAt(at(12)); p.tickAt(at(12, 10)); p.tickAt(at(12, 20))
        assertEquals("강남역 15:00 약속 · TMAP 키로 장소를 못 찾았어. openapi.sk.com에서 'TMAP' 상품도 신청했는지 확인해 줘", p.notices.single().text)
    }

    @Test fun noLocationDoesNotSpendQuota() = runTest {
        p.here = null
        p.tickAt(at(12)); p.tickAt(at(12, 10)); p.tickAt(at(12, 20))
        assertEquals(0, p.book.quotaUsed)
        assertEquals("강남역 15:00 약속 · 현재 위치를 못 잡았어", p.notices.single().text)
    }

    @Test fun permissionLostKeepsTrips() = runTest {
        p.tickAt(at(12)); p.events = null
        assertEquals(at(13, 58), p.tickAt(at(13, 48)))
    }

    @Test fun mutedStaysMuted() = runTest {
        p.tickAt(at(12)); p.engine.mute(event().ref)
        listOf(at(13, 48), at(13, 58), at(14, 8)).forEach { assertNull(p.tickAt(it)) }
        assertEquals(emptyList(), p.kinds)
    }

    @Test fun travelTimeAnswers() = runTest {
        p.clock = at(13)
        p.answer = { TransitRoute(42, 1, listOf("수도권2호선", "간선:146")) }
        assertEquals("강남역까지 대중교통 42분, 환승 1번(수도권2호선 → 간선:146)", p.engine.travelTime("강남역", null))
        assertEquals("강남역까지 대중교통 42분, 환승 1번(수도권2호선 → 간선:146). 15:00까지 가려면 14:08에 출발(여유 10분)",
            p.engine.travelTime("강남역", at(15)))
        assertEquals(2, p.book.quotaUsed)
        assertTrue(p.engine.travelTime("강남역", at(13, 30)).endsWith(". 13:30까지는 지금 나가도 12분 늦어"))
    }

    @Test fun travelTimeWarnsWhenQuotaIsLow() = runTest {
        p.clock = at(13); p.book = DepartureBook(quotaDay = "2026-12-23", quotaUsed = 7)
        assertTrue(p.engine.travelTime("강남역", null).endsWith(" · 오늘 조회 2번 남음"))
        p.book = p.book.copy(quotaUsed = 10)
        assertEquals("오늘 길찾기 조회를 다 썼어", p.engine.travelTime("강남역", null))
    }

    @Test fun travelTimeProblems() = runTest {
        p.found = { listOf(Place("본사 A", "강남", GANGNAM), Place("본사 B", "중구", HOME)) }
        assertEquals("장소가 여러 곳이야. 어디인지 물어볼 것: 본사 A(강남) / 본사 B(중구)", p.engine.travelTime("본사", null))
        p.found = { emptyList() }
        assertEquals("장소를 못 찾았어: 본사", p.engine.travelTime("본사", null))
        p.found = { listOf(Place("강남역", "", GANGNAM)) }
        p.here = GeoPoint(GANGNAM.lat + 0.0027, GANGNAM.lng)
        assertEquals("이미 근처야(약 300m)", p.engine.travelTime("강남역", null))
        p.here = null
        assertEquals("현재 위치를 못 잡았어", p.engine.travelTime("강남역", null))
        assertEquals(0, p.departs.size)
    }

    @Test fun reserveThenNotify() = runTest {
        p.events = emptyList(); p.clock = at(11)
        assertEquals("15:00까지 강남역, 나갈 때 알려줄게", p.engine.reserve("강남역", at(15)))
        p.engine.reserve("강남역", at(15))
        assertEquals(1, p.book.trips.size)
        assertEquals(at(12), p.tickAt(at(11, 1)))
        assertEquals("이미 지난 시각이야", p.engine.reserve("강남역", at(10)))
        p.found = { emptyList() }
        assertEquals("장소를 못 찾았어: 어딘가", p.engine.reserve("어딘가", at(16)))
        assertEquals(1, p.book.trips.size)
    }

    @Test fun placeFoundADayAgoIsLookedUpAgain() = runTest {
        p.events = emptyList(); p.clock = at(9)
        p.engine.reserve("강남역", at(15)); p.engine.reserve("강남역", at(15, day = 25))
        assertEquals(2, p.placeCalls)
        p.tickAt(at(12))
        assertEquals(2, p.placeCalls)
        p.tickAt(at(12, day = 25))
        assertEquals(3, p.placeCalls)
        assertEquals(2, p.departs.size)
    }

    @Test fun oldPlaceIsNotUsedWhenLookupFails() = runTest {
        p.events = emptyList(); p.clock = at(9)
        p.engine.reserve("강남역", at(15, day = 25))
        p.found = { throw TravelException(TravelError.NETWORK) }
        assertEquals(at(12, 10, day = 25), p.tickAt(at(12, day = 25)))
        assertEquals(0, p.departs.size)
        assertNull(p.book.trips.single().to)
    }

    @Test fun reserveForTomorrowSaysTheDate() = runTest {
        p.clock = at(11)
        assertEquals("12/24 09:00까지 강남역, 나갈 때 알려줄게", p.engine.reserve("강남역", at(9, day = 24)))
    }

    @Test fun cancelByWord() = runTest {
        p.events = listOf(event(id = 1), event(id = 2, begin = at(18), title = "저녁"))
        p.tickAt(at(9))
        p.engine.cancel("부산").let { assertTrue(it.startsWith("오류") && "강남역(치과)" in it && "강남역(저녁)" in it, it) }
        assertEquals("여러 개야. 어느 것인지 물어볼 것: 15:00 강남역(치과) / 18:00 강남역(저녁)", p.engine.cancel("강남역"))
        assertEquals("강남역 출발 알림을 껐어", p.engine.cancel("치과"))
        assertEquals(at(15), p.tickAt(at(12)))
        assertFalse(p.departs.any())
    }

    @Test fun farPlaceIsCalculatedEarlyEvenIfLocationWasMissingAtFirst() = runTest {
        p.here = null
        assertEquals(at(1, 30), p.tickAt(at(1)))
        p.here = GeoPoint(35.115, 129.041)
        assertTrue(p.tickAt(at(1, 30))!! < at(7))
        assertEquals(emptyList(), p.departs)
    }

    @Test fun repeatingUnknownPlaceIsAskedOnlyOnce() = runTest {
        p.found = { emptyList() }
        p.events = listOf(event(place = "3층 회의실"), event(place = "3층 회의실", begin = at(17)))
        p.tickAt(at(9))
        p.events = listOf(event(place = "3층 회의실", begin = at(15, day = 24)))
        p.tickAt(at(16))
        assertEquals(1, p.notices.size)
    }

    @Test fun outdatedNoticeIsDismissed() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48)); p.tickAt(at(13, 58))
        assertEquals(emptyList(), p.dismissed)
        p.events = listOf(event(begin = at(17)))
        p.tickAt(at(14))
        assertEquals(listOf(event().ref), p.dismissed)
        p.events = listOf(event(begin = at(17), place = "서울숲"))
        p.tickAt(at(14, 1))
        assertEquals(event(begin = at(17)).ref, p.dismissed.last())
        p.engine.cancel("서울숲")
        assertEquals(3, p.dismissed.size)
    }

    @Test fun cancelByTime() = runTest {
        p.events = emptyList(); p.clock = at(9)
        p.engine.reserve("강남역", at(15)); p.engine.reserve("강남역", at(16))
        assertEquals("강남역 출발 알림을 껐어", p.engine.cancel("강남역", at(15)))
        assertEquals(at(13), p.tickAt(at(12)))
    }

    @Test fun nearbyHoursBeforeIsCheckedAgain() = runTest {
        p.here = GANGNAM
        assertEquals(at(12, 30), p.tickAt(at(12)))
        p.here = HOME
        assertEquals(at(13, 48), p.tickAt(at(12, 30)))
        assertEquals(1, p.departs.size)
    }

    @Test fun nearbyUntilTheEndStaysQuiet() = runTest {
        p.here = GANGNAM
        var next = p.tickAt(at(12))
        var wakes = 0
        while (next != null) { next = p.tickAt(next); wakes++ }
        assertTrue(wakes <= 6, "$wakes")
        assertEquals(0, p.departs.size + p.notices.size)
    }

    @Test fun networkStillRetriesAfterBeingNearby() = runTest {
        p.here = GANGNAM; p.tickAt(at(12))
        p.here = HOME; p.answer = fail(TravelError.NETWORK)
        assertEquals(at(12, 40), p.tickAt(at(12, 30)))
        assertEquals(emptyList(), p.kinds)
    }

    @Test fun cancelsEventDaysAhead() = runTest {
        p.events = listOf(event(begin = at(15, day = 26)))
        p.tickAt(at(9))
        assertEquals("강남역 출발 알림을 껐어", p.engine.cancel("강남역"))
        assertTrue(p.engine.cancel("강남역").startsWith("오류: '강남역' 출발 알림이 없음"))
        listOf(at(9, day = 24), at(12, day = 26), at(14, 8, day = 26)).forEach { p.tickAt(it) }
        assertEquals(0, p.departs.size + p.notices.size)
    }

    @Test fun muteDuringSlowTickStopsTheNotice() = runTest {
        p.tickAt(at(12)); p.tickAt(at(13, 48))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        p.beforeLocation = { gate.await() }
        p.clock = at(13, 58)
        val tick = launch { p.engine.tick() }
        testScheduler.runCurrent()
        val mute = launch { p.engine.mute(event().ref) }
        testScheduler.runCurrent()
        gate.complete(Unit)
        tick.join(); mute.join()
        assertEquals(emptyList(), p.kinds)
        assertEquals(TripStage.DONE, p.book.trips.single().stage)
    }

    @Test fun planRideFallsBackToDistance() = runTest {
        val p = FakePorts()
        p.answer = { throw TravelException(TravelError.NETWORK) }
        val plan = (p.engine.planRide("강남역") as eve.core.ride.RideStart.Ready).plan
        assertEquals(GANGNAM, plan.goal)
        assertTrue(plan.legs.isEmpty())
        assertTrue("인터넷" in eve.core.ride.RideText.started(plan))
        p.here = GANGNAM
        assertEquals("이미 근처야", (p.engine.planRide("강남역") as eve.core.ride.RideStart.Missed).reason)
        p.here = HOME; p.dailyLimit = 1
        assertTrue("다 썼어" in (p.engine.planRide("강남역") as eve.core.ride.RideStart.Ready).plan.why!!)
        p.found = { emptyList() }
        assertTrue(p.engine.planRide("없는곳") is eve.core.ride.RideStart.Missed)
    }
}
