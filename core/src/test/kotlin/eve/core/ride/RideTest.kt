package eve.core.ride

import eve.core.ride.RideAlert.Kind
import eve.core.travel.GeoPoint
import eve.core.travel.Place
import eve.core.travel.TransitRoute
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class RideTest {
    private val perKm = 1 / 111.195
    /** 북쪽으로 km, 동쪽으로 km(대략). */
    private fun at(north: Double, east: Double = 0.0) = GeoPoint(37.0 + north * perKm, 127.0 + east * perKm / 0.7986)
    private fun line(name: String, km: List<Double>, sec: Int = 120, rail: Boolean = true) =
        RideLeg(name, rail, km.mapIndexed { i, k -> RideStop("$name$i", at(k)) }, sec * (km.size - 1))
    private val ten = RidePlan("J", at(10.0), listOf(line("A", (0..10).map { it.toDouble() })), 22)

    /** 2분에 1km씩 간다. [see]가 null을 주면 위치가 안 잡힌 것. 알림마다 그때의 km를 적는다. */
    private fun ride(t: RideTracker, minutes: Int, see: (km: Double) -> Double?, count: (km: Double) -> Int = { 0 }, acc: Double = 50.0, kmPerMin: Double = 0.5): List<Pair<Kind, Double>> {
        val out = mutableListOf<Pair<Kind, Double>>()
        var now = 0L
        while (now <= minutes * 60_000L && !t.done) {
            val km = now / 60_000.0 * kmPerMin
            val seen = see(km)
            t.update(now, seen?.let { RideFix(at(it), acc, now) }, count(km))?.let { out += it.kind to km }
            now += t.nextMs
        }
        return out
    }

    @Test fun wakesOneStopBeforeAndAtArrival() {
        val t = RideTracker(ten, 0)
        val got = ride(t, 21, { minOf(it, 10.0) })
        assertEquals(listOf(Kind.SOON, Kind.NOW), got.map { it.first })
        assertTrue(got[0].second in 8.6..9.3, "$got")
        assertTrue(got[1].second in 9.3..9.9, "$got")
        assertEquals(0, t.left)
    }

    @Test fun keepsWatchRarelyWhenFar() {
        val t = RideTracker(ten, 0)
        t.update(0, RideFix(at(0.0), 50.0, 0), 0)
        assertEquals(90_000, t.nextMs)
        assertEquals(10, t.left)
        t.update(360_000, RideFix(at(3.1), 50.0, 360_000), 0)
        assertEquals(7, t.left)
    }

    @Test fun lostUndergroundWakesEarlyNotLate() {
        for (from in listOf(0.0, 3.0, 6.0)) {
            val t = RideTracker(ten, 0)
            val got = ride(t, 25, { if (it <= from) it else null })
            assertEquals(listOf(Kind.SOON, Kind.NOW), got.map { it.first }, "$from")
            assertTrue(got[0].second in 6.5..9.0, "$from $got")
            assertTrue(got[1].second <= 10.0, "$from $got")
        }
    }

    @Test fun stuckCellTowerCountsAsLost() {
        val got = ride(RideTracker(ten, 0), 25, { minOf(it, 4.0) })
        assertTrue(got.first().second in 6.5..9.0, "$got")
    }

    @Test fun waitingAtHomeDoesNotWake() {
        assertEquals(emptyList(), ride(RideTracker(ten, 0), 60, { 0.0 }))
    }

    @Test fun stationCountOnlyBringsForward() {
        fun start(count: (Double) -> Int) = ride(RideTracker(ten, 0), 30, { if (it < 0.1) it else null }, count, kmPerMin = 0.8).first().second
        assertTrue(start { it.toInt() } in 8.9..9.6) // 예상보다 빨리 달려도 센 역으로 맞춘다
        assertTrue(start { 0 } > 10)
        val silly = ride(RideTracker(ten, 0), 30, { if (it < 0.1) it else null }, { 30 }).first().second
        assertTrue(silly >= 4.9, "절반도 안 지났는데 센 수를 믿지 않는다: $silly")
    }

    @Test fun wrongGuessIsTakenBackWhenLocationReturns() {
        val t = RideTracker(ten, 0)
        // 열차가 절반 속도로 가서 일찍 깨웠다가, 위치가 돌아오면 다시 지켜본다
        val got = ride(t, 45, { if (it in 0.5..6.0) null else minOf(it, 10.0) }, kmPerMin = 0.25)
        assertEquals(Kind.SOON, got.first().first)
        assertTrue(got.takeLast(2).map { it.first } == listOf(Kind.SOON, Kind.NOW) && got.last().second > 9.3, "$got")
    }

    @Test fun saysWhenPassed() {
        val seen = ride(RideTracker(ten, 0), 30, { it })
        assertEquals(listOf(Kind.SOON, Kind.NOW, Kind.PASSED), seen.map { it.first })
        assertTrue(seen.last().second < 11.6, "$seen")
        // 끊겼다가 이미 지난 곳에서 잡혔을 때
        val t = RideTracker(ten, 0)
        assertNull(t.update(0, RideFix(at(8.0), 50.0, 0), 0))
        assertNull(t.update(60_000, RideFix(at(12.0), 50.0, 60_000), 0))
        t.update(75_000, RideFix(at(12.3), 50.0, 75_000), 0)
        assertEquals(Kind.PASSED, t.update(90_000, RideFix(at(12.6), 50.0, 90_000), 0)?.kind)
    }

    @Test fun wakesAtTransfersToo() {
        val p = RidePlan("J", at(8.0), listOf(line("A", listOf(0.0, 1.0, 2.0, 3.0, 4.0)), line("B", listOf(4.0, 5.0, 6.0, 7.0, 8.0))), 16)
        val t = RideTracker(p, 0)
        val alerts = mutableListOf<RideAlert>()
        var now = 0L
        while (!t.done && now < 20 * 60_000) {
            t.update(now, RideFix(at(now / 120_000.0), 50.0, now), 0)?.let { alerts += it; if (it.kind == Kind.SOON) t.awake(now) }
            now += t.nextMs
        }
        assertEquals(listOf("A4" to "B", "B4" to null), alerts.filter { it.kind == Kind.SOON }.map { it.stop to it.change })
        assertTrue(t.done)
    }

    @Test fun otherRouteStillWakesAtTheEnd() {
        val p = RidePlan("J", at(8.0), listOf(line("A", listOf(0.0, 1.0)).let { it.copy(stops = it.stops.map { s -> s.copy(point = at(0.0, if (s.name == "A0") 0.0 else 5.0)) }) },
            RideLeg("B", true, listOf(RideStop("B0", at(0.0, 5.0)), RideStop("B1", at(7.0, 1.0)), RideStop("J", at(8.0))), 600)), 16)
        val got = ride(RideTracker(p, 0), 17, { minOf(it, 8.0) })
        assertTrue(got.isNotEmpty() && got.first().second in 6.0..7.9, "$got")
    }

    @Test fun fastTrainIsNotWokenHalfAnHourEarly() {
        val ktx = RidePlan("천안", at(80.0), listOf(line("KTX", listOf(0.0, 80.0), sec = 1_800)), 30)
        val got = ride(RideTracker(ktx, 0), 30, { minOf(it, 80.0) }, kmPerMin = 2.7)
        assertEquals(Kind.SOON, got.first().first)
        assertTrue(got.first().second in 65.0..78.0, "$got")
    }

    @Test fun withoutStopsUsesDistance() {
        val p = RidePlan("J", at(10.0), why = "오늘 길찾기 조회를 다 썼어")
        val got = ride(RideTracker(p, 0), 21, { minOf(it, 10.0) })
        assertEquals(listOf(Kind.SOON, Kind.NOW), got.map { it.first })
        assertTrue(got[0].second in 8.2..9.2, "$got")
        assertNull(RideTracker(p, 0).left)
    }

    @Test fun givesUpEventually() {
        val t = RideTracker(ten, 0)
        assertFalse(t.expired(3 * 3_600_000)); assertTrue(t.expired(5 * 3_600_000))
    }

    @Test fun picksTheRouteThatEndsAtTheStation() {
        fun route(line: String, end: String, rail: Boolean) = TransitRoute(30, 0, listOf(line)).apply {
            legs = listOf(RideLeg(line, rail, listOf(RideStop("x", at(0.0)), RideStop(end, at(1.0))), 60))
        }
        val place = Place("강남역 2호선", "서울", at(1.0))
        val all = listOf(route("간선:146", "강남역12번출구", false), route("간선:147", "강남역", false), route("수도권2호선", "강남", true))
        assertEquals("수도권2호선", ridePlan("강남역", place, all).legs.single().line)
        assertEquals("간선:146", ridePlan("강남역", place, all.take(1)).legs.single().line)
        assertTrue(ridePlan("강남역", place, listOf(TransitRoute(30, 0, listOf("a")))).legs.isEmpty())
    }

    @Test fun particlesFollowTheName() {
        fun say(k: Kind, stop: String, change: String? = null) = RideText.alert(RideAlert(k, stop, change, false))
        assertEquals("곧 강남이에요. 내릴 준비 하세요.", say(Kind.SOON, "강남"))
        assertEquals("종로3가예요. 내려서 수도권5호선으로 갈아타세요!", say(Kind.NOW, "종로3가", "수도권5호선"))
        assertEquals("곧 사당이에요. 146번 버스로 갈아탈 준비 하세요.", say(Kind.SOON, "사당", "간선:146"))
        assertEquals("종로3가를 지나친 것 같아요. 다음에 내리세요.", say(Kind.PASSED, "종로3가"))
    }

    @Test fun savesAndSpeaks() {
        val s = RideSave(ten, 5, 0)
        assertEquals(s, RideSave.decode(s.encode()))
        assertNull(RideSave.decode("x"))
        assertEquals("J까지 10정거장, 22분쯤(A). 한 정거장 전에 깨울게", RideText.started(ten))
        assertEquals("J까지 약 4정거장", RideText.progress(ten, 4, true))
    }

    /** 50Hz로 흉내 낸 지하철. 달릴 때 떨리고 설 때 잠잠하다. */
    private class Shaker(val c: StationCounter) {
        private var t = 0L
        private val r = Random(1)
        fun go(sec: Int, amp: Double) = repeat(sec * 50) { i ->
            t += 20
            c.add(t, (amp * (r.nextDouble() - 0.5)).toFloat(), 0f, (9.8 + amp * sin(i * 2 * PI * 7 / 50)).toFloat())
        }
    }

    @Test fun countsStations() {
        val c = StationCounter()
        Shaker(c).run {
            go(60, 3.0); go(40, 0.02) // 걸어와서 기다림
            repeat(5) { go(90, 0.3); go(25, 0.02) }
            go(90, 0.3); go(5, 0.02); go(60, 0.3) // 잠깐 느려진 것은 세지 않는다
        }
        assertEquals(5, c.count)
        val mid = StationCounter()
        Shaker(mid).run { go(60, 0.3); go(25, 0.02); go(60, 0.3) }
        assertEquals(1, mid.count, "달리는 중에 켜도 첫 역을 센다")
    }
}
