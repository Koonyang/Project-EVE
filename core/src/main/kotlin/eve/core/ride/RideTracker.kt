package eve.core.ride

import eve.core.travel.GeoPoint
import eve.core.travel.distanceMeters

/** 잡힌 위치 하나. 시각은 잠들지 않는 시계(ms). */
data class RideFix(val point: GeoPoint, val accuracy: Double, val at: Long)

/** @param change 갈아탈 노선. 마지막 내릴 곳이면 null. @param guess 위치 없이 어림했는지. */
data class RideAlert(val kind: Kind, val stop: String, val change: String?, val guess: Boolean) {
    enum class Kind { SOON, NOW, PASSED }
}

/**
 * 언제 깨울지 정한다. 위치가 잡히면 위치가 기준이고, 끊기면 예상 시각과 흔들림으로 센 역 수 중 빠른 쪽으로 깨운다.
 * 헷갈리면 일찍 깨우는 쪽을 고른다.
 */
class RideTracker(val plan: RidePlan, private val startedAt: Long, leg: Int = 0) {
    var leg = leg.coerceIn(0, (plan.legs.size - 1).coerceAtLeast(0)); private set
    private enum class Stage { RIDING, SOON, NOW, PASSED }
    private var stage = Stage.RIDING
    private var guessed = false
    /** 지금 구간에서 지나온 정거장 번호. */
    private var index = 0
    private val speeds = ArrayDeque<Double>()
    private var first: RideFix? = null
    private var last: RideFix? = null
    private var moved = false
    private var nearest = Double.MAX_VALUE
    private var before = Double.MAX_VALUE
    private var away = 0
    private var arrivedAt: Long? = null
    private var soonAt = 0L

    /** 마지막으로 나아간 걸 확인한 때와, 그때 센 역 수. 위치가 끊기면 여기서부터 센다. */
    private var anchor = startedAt
    private var anchorPoint: GeoPoint? = null
    private var anchorCount = 0
    private var counted = 0
    private var distance = Double.MAX_VALUE
    private var lastGood = startedAt

    var done = false; private set

    private val legNow: RideLeg? get() = plan.legs.getOrNull(leg)
    private val final: Boolean get() = leg >= plan.legs.size - 1
    private val target: RideStop get() = legNow?.stops?.last() ?: RideStop(plan.to, plan.goal)
    /** 최근 가장 빨랐던 속도(m/s). 서행 중에 느리게 보고 늦지 않으려고 큰 값을 쓴다. */
    private val speed: Double get() = speeds.maxOrNull() ?: 0.0

    /** 지금 정거장을 어림하고 있는지. */
    var blind = false; private set

    /** 마지막 목적지까지 남은 정거장. 모르면 null. */
    val left: Int? get() = legNow?.let { l ->
        val here = (index + if (blind) counted - anchorCount else 0).coerceAtMost(l.stops.size - 1)
        l.stops.size - 1 - here + plan.legs.drop(leg + 1).sumOf { it.stops.size - 1 }
    }
    /** 위치로 지나온 것을 확인한 정거장 수. 역 세기가 맞는지 견줄 때 쓴다. */
    val passed: Int get() = plan.legs.take(leg).sumOf { it.stops.size - 1 } + index

    /** 다음에 볼 때까지(ms). */
    val nextMs: Long get() = when {
        blind || stage != Stage.RIDING || distance == Double.MAX_VALUE -> MIN_GAP_MS
        else -> ((distance - soonRadius()).coerceAtLeast(0.0) / maxOf(speed, 8.0) / 3 * 1000).toLong().coerceIn(MIN_GAP_MS, MAX_GAP_MS)
    }

    private fun soonRadius(): Double {
        val quick = maxOf(1_500.0, speed * SOON_SEC)
        val gap = legNow?.stops?.let { distanceMeters(it[it.size - 2].point, it.last().point) * 1.05 } ?: return quick
        return minOf(gap, quick).coerceAtLeast(600.0)
    }

    /** 위치를 잡아 봤다. 못 잡았으면 [fix]는 null. [count]는 처음부터 흔들림으로 센 역 수. */
    fun update(now: Long, fix: RideFix?, count: Int): RideAlert? {
        counted = count
        if (done) return null
        val good = fix?.takeIf { it.accuracy <= USABLE_M }
        if (good != null) {
            lastGood = now
            located(now, good)?.let { return it }
            if (done) return null
        }
        // 기지국 위치는 지하에서 한곳에 멈춰 있기도 한다. 움직이는 중인데 오래 그대로면 끊긴 것으로 본다.
        val stuck = (moved || count - anchorCount >= 2) && now - anchor > STUCK_MS
        blind = now - lastGood > LOST_MS || stuck
        return if (blind) guess(now) else null
    }

    private fun located(now: Long, fix: RideFix): RideAlert? {
        track(fix)
        skipAhead(fix)
        val l = legNow
        if (l != null) index = maxOf(index, nearestStop(l, fix))
        distance = (distanceMeters(fix.point, target.point) - (fix.accuracy / 2).coerceAtMost(400.0)).coerceAtLeast(0.0)
        val from = anchorPoint
        if (from == null || distanceMeters(from, fix.point) >= maxOf(150.0, fix.accuracy.coerceAtMost(400.0))) {
            anchorPoint = fix.point; anchor = now; anchorCount = counted
        }
        // 어림해서 깨웠는데 아직 멀었으면 다시 지켜본다.
        if (guessed && stage != Stage.RIDING && distance > soonRadius() * 1.5) { stage = Stage.RIDING; guessed = false; nearest = Double.MAX_VALUE; arrivedAt = null }
        if (waiting(l, fix)) return null
        // 위치가 튀어 속도가 부풀어도 앞 역에서 "지금 내리세요"라고 하지 않게 정거장 간격의 절반을 넘지 않는다.
        val half = l?.stops?.let { distanceMeters(it[it.size - 2].point, it.last().point) / 2 } ?: 1_500.0
        val nowRadius = (speed * NOW_SEC).coerceIn(350.0, 1_500.0).coerceAtMost(half.coerceAtLeast(300.0))
        if (stage < Stage.NOW && distance <= nowRadius) return alert(Stage.NOW, now)
        if (stage == Stage.RIDING && distance <= soonRadius()) return alert(Stage.SOON, now)
        return leaving(now, fix, l)
    }

    /** 지나쳤는지, 내렸는지. */
    private fun leaving(now: Long, fix: RideFix, l: RideLeg?): RideAlert? {
        val d = distanceMeters(fix.point, target.point)
        val leaving = if (stage == Stage.RIDING) beyond(l, fix) && d > before + 50 else d > nearest + PASSED_M && fix.accuracy <= 400
        before = d
        if (stage != Stage.RIDING) nearest = minOf(nearest, d)
        away = if (leaving) away + 1 else 0
        if (away >= 2) {
            if (!final) { advance(now); return null }
            if (stage != Stage.PASSED) return alert(Stage.PASSED, now)
        }
        if (final && now - (arrivedAt ?: now) > STAY_MS && (stage == Stage.PASSED || d <= PASSED_M)) done = true
        return null
    }

    /** 끊긴 사이에 내릴 곳을 지나 그 너머에 있는지. */
    private fun beyond(l: RideLeg?, fix: RideFix): Boolean {
        val s = l?.stops ?: return false
        val prev = s[s.size - 2].point
        return s.minBy { distanceMeters(it.point, fix.point) } == s.last() &&
            distanceMeters(prev, fix.point) > distanceMeters(prev, s.last().point) * 1.1
    }

    /** 한 정거장만 타는 구간에서 아직 타는 곳에 있으면 깨우지 않는다. */
    private fun waiting(l: RideLeg?, fix: RideFix) =
        l != null && l.stops.size == 2 && distanceMeters(l.stops[0].point, fix.point) < minOf(300.0, distanceMeters(l.stops[0].point, l.stops[1].point) / 2)

    private fun track(fix: RideFix) {
        val a = first ?: fix.also { first = it }
        if (distanceMeters(a.point, fix.point) > 500 + fix.accuracy.coerceAtMost(500.0)) moved = true
        last?.let { p ->
            val sec = (fix.at - p.at) / 1000.0
            val m = distanceMeters(p.point, fix.point)
            if (sec >= 5 && m > (p.accuracy + fix.accuracy) / 2) {
                speeds.addLast((m / sec).coerceAtMost(90.0))
                if (speeds.size > 5) speeds.removeFirst()
            }
        }
        last = fix
    }

    /** 알려준 길과 다르게 갈아탔어도, 뒤 구간의 정거장 위에 있으면 그 구간으로 넘어간다. */
    private fun skipAhead(fix: RideFix) {
        val l = legNow ?: return
        val off = l.stops.minOf { distanceMeters(it.point, fix.point) }
        val end = plan.legs.last().stops
        val near = minOf(1_500.0, distanceMeters(end[end.size - 2].point, end.last().point))
        if (!final && off > 1_000 && distanceMeters(end.last().point, fix.point) <= near) { leg = plan.legs.lastIndex; reset(); return }
        for (j in plan.legs.lastIndex downTo leg + 1) {
            val on = plan.legs[j].stops.drop(1).minOf { distanceMeters(it.point, fix.point) }
            if (on < 300 && off > 1_000) { leg = j; reset(); return }
        }
    }

    private fun nearestStop(l: RideLeg, fix: RideFix): Int {
        val (i, m) = l.stops.mapIndexed { i, s -> i to distanceMeters(s.point, fix.point) }.minBy { it.second }
        return if (m <= 1_000) i else 0
    }

    private fun guess(now: Long): RideAlert? {
        val l = legNow
        val stopsLeft = l?.let { it.stops.size - 1 - index }
        val total = if (l != null) ((l.stops.size - 1 - index) * l.pace).toLong() else ((if (distance < Double.MAX_VALUE) distance else distanceFromStart()) / maxOf(speed, 10.0)).toLong()
        val lead = (l?.pace ?: SOON_SEC).coerceIn(60, SOON_SEC)
        val margin = maxOf(60L, total * 15 / 100)
        val passed = (now - anchor) / 1000
        val late = if (guessed) STAY_MS + margin * 1000 else STAY_MS
        val steps = if (l?.rail == true) counted - anchorCount else 0
        // 센 수가 하나 모자랄 때가 바로 앞 역을 떠난 때다.
        val countedOut = stopsLeft != null && steps > 0 && steps >= stopsLeft - 1 && passed * 2 >= total
        if (stage == Stage.RIDING && (passed >= total - lead - margin || countedOut)) return alert(Stage.SOON, now, guess = true)
        if (stage == Stage.SOON && now - soonAt >= lead * 700L) return alert(Stage.NOW, now, guess = true)
        if (stage >= Stage.NOW && now - (arrivedAt ?: now) > late) { if (final) done = true else advance(now) }
        return null
    }

    private fun distanceFromStart() = first?.let { distanceMeters(it.point, target.point) } ?: 5_000.0

    private fun alert(to: Stage, now: Long, guess: Boolean = false): RideAlert {
        stage = to
        guessed = guess
        if (to == Stage.SOON) soonAt = now else arrivedAt = now
        val kind = when (to) { Stage.NOW -> RideAlert.Kind.NOW; Stage.PASSED -> RideAlert.Kind.PASSED; else -> RideAlert.Kind.SOON }
        return RideAlert(kind, target.name, if (final) null else plan.legs[leg + 1].line.ifBlank { "다음 차" }, guess)
    }

    /** 일어났다고 눌렀다. 갈아타는 곳이면 다음 구간을 지켜보고, 내릴 곳이면 끝낸다. */
    fun awake(now: Long) {
        if (stage == Stage.RIDING) return // 어림이 틀려 다시 지켜보는 중에 옛 알림을 누른 것
        if (final) done = true else advance(now)
    }

    private fun advance(now: Long) { leg++; anchor = now; anchorCount = counted; anchorPoint = null; reset() }

    private fun reset() { index = 0; stage = Stage.RIDING; guessed = false; nearest = Double.MAX_VALUE; before = Double.MAX_VALUE; away = 0; arrivedAt = null; distance = Double.MAX_VALUE }

    /** 너무 오래 걸려서 그만둘 때가 됐는지. */
    fun expired(now: Long): Boolean = now - startedAt > maxOf(4 * 3_600_000L, (plan.minutes ?: 0) * 3 * 60_000L)

    private companion object {
        /** 이보다 흐린 위치는 못 잡은 것으로 친다. */
        const val USABLE_M = 1_500.0
        const val LOST_MS = 90_000L
        const val STUCK_MS = 4 * 60_000L
        const val SOON_SEC = 180
        const val NOW_SEC = 40
        const val PASSED_M = 700.0
        const val STAY_MS = 5 * 60_000L
        const val MIN_GAP_MS = 15_000L
        const val MAX_GAP_MS = 90_000L
    }
}
