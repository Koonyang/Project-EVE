package eve.core

import kotlin.math.sqrt

private const val HOUR = 3_600_000L
private const val MINUTE = 60_000L

/** 마이크를 켜고 이름 호출을 기다리는 이유. 알림에 그대로 보여준다. */
enum class ListenReason(val label: String) {
    AWAY("집 밖"),
    AFTER_SLEEP("자고 일어남"),
    HEAVY_USE("폰 오래 쓰는 중"),
    DROPPED("떨어뜨림 감지"),
    CHARGING("충전 중"),
    HEADSET("이어폰 연결됨"),
}

/** 사용자가 고른 듣기 상황. 시간 값이 0이면 그 상황은 꺼짐. */
data class ListenRules(
    val away: Boolean = true,
    val sleepHours: Int = 0,
    val heavyUseHours: Int = 0,
    val drop: Boolean = false,
    val charging: Boolean = false,
    val headset: Boolean = false,
) {
    val needsTimeline get() = sleepHours > 0 || heavyUseHours > 0

    companion object {
        /** 기상 후 화면을 켜도 이만큼은 계속 듣는다. */
        const val SLEEP_GRACE_MS = 30 * MINUTE
        /** 떨어뜨린 뒤 이만큼 듣는다. */
        const val DROP_WINDOW_MS = 10 * MINUTE
    }
}

/**
 * 화면 켜짐/꺼짐 이력. 연속 사용 시간과 직전의 긴 꺼짐(수면)을 기억한다.
 * gapMs 이하로 잠깐 끈 건 연속 사용이 끊긴 걸로 보지 않는다.
 */
class ScreenTimeline(
    screenOn: Boolean,
    now: Long,
    private val gapMs: Long = 5 * MINUTE,
    private val graceMs: Long = ListenRules.SLEEP_GRACE_MS,
) {
    var screenOn = screenOn
        private set
    private var offSince: Long? = if (screenOn) null else now
    private var useSince: Long? = if (screenOn) now else null
    private var lastOffAt: Long? = null

    /** 가장 최근의 긴 꺼짐 구간(길이, 끝난 시각). */
    var lastSleepMs = 0L
        private set
    var lastSleepEnd = 0L
        private set

    fun update(on: Boolean, now: Long) {
        if (on == screenOn) return
        screenOn = on
        if (on) {
            val since = offSince ?: now
            val dur = now - since
            // 짧게 확인하고 다시 끈 구간이 방금 끝난 긴 수면 기록을 덮지 않게 한다.
            if (dur > lastSleepMs || now - lastSleepEnd > graceMs) {
                lastSleepMs = dur
                lastSleepEnd = now
            }
            val off = lastOffAt
            if (useSince == null || off == null || now - off > gapMs) useSince = now
            offSince = null
        } else {
            offSince = now
            lastOffAt = now
        }
    }

    fun offFor(now: Long): Long = offSince?.let { now - it } ?: 0L

    fun usingFor(now: Long): Long = if (screenOn) useSince?.let { now - it } ?: 0L else 0L

    fun offSince(): Long? = offSince
    fun useSince(): Long? = if (screenOn) useSince else null
}

/** 듣기 판단에 필요한 기기 상태. */
data class DeviceState(
    val now: Long,
    val screenOn: Boolean,
    val ssid: String?,
    val wifiConnected: Boolean,
    val charging: Boolean = false,
    val headset: Boolean = false,
    val lastDropAt: Long? = null,
)

/** 지금 들어야 하는 이유들. 비어 있으면 듣지 않는다. */
fun listenReasons(
    rules: ListenRules,
    homeSsid: String?,
    state: DeviceState,
    timeline: ScreenTimeline?,
): Set<ListenReason> {
    val out = linkedSetOf<ListenReason>()
    val now = state.now
    if (rules.away && shouldListen(true, state.screenOn, state.ssid, homeSsid, state.wifiConnected)) {
        out += ListenReason.AWAY
    }
    if (timeline != null && rules.sleepHours > 0) {
        val need = rules.sleepHours * HOUR
        val sleeping = !state.screenOn && timeline.offFor(now) >= need
        val justWoke = timeline.lastSleepMs >= need && now - timeline.lastSleepEnd < ListenRules.SLEEP_GRACE_MS
        if (sleeping || justWoke) out += ListenReason.AFTER_SLEEP
    }
    if (timeline != null && rules.heavyUseHours > 0 && state.screenOn &&
        timeline.usingFor(now) >= rules.heavyUseHours * HOUR
    ) out += ListenReason.HEAVY_USE
    if (rules.drop && state.lastDropAt != null && now - state.lastDropAt < ListenRules.DROP_WINDOW_MS) {
        out += ListenReason.DROPPED
    }
    if (rules.charging && state.charging) out += ListenReason.CHARGING
    if (rules.headset && state.headset) out += ListenReason.HEADSET
    return out
}

/** 시간이 지나기만 해도 판단이 바뀌는 다음 시각. 없으면 null. */
fun nextListenCheck(rules: ListenRules, state: DeviceState, timeline: ScreenTimeline?): Long? {
    val now = state.now
    val c = mutableListOf<Long>()
    if (timeline != null && rules.sleepHours > 0) {
        timeline.offSince()?.let { c += it + rules.sleepHours * HOUR }
        if (timeline.lastSleepMs >= rules.sleepHours * HOUR) c += timeline.lastSleepEnd + ListenRules.SLEEP_GRACE_MS
    }
    if (timeline != null && rules.heavyUseHours > 0) {
        timeline.useSince()?.let { c += it + rules.heavyUseHours * HOUR }
    }
    if (rules.drop) state.lastDropAt?.let { c += it + ListenRules.DROP_WINDOW_MS }
    return c.filter { it > now }.minOrNull()
}

/**
 * 낙하 감지: 자유낙하(가속도 크기 ≈ 0)가 잠깐 이어진 뒤 1초 안에 큰 충격이 오면 떨어진 것으로 본다.
 * 값은 m/s², 시각은 ms.
 */
class DropDetector(
    private val freeFallThreshold: Float = 3f,
    private val minFreeFallMs: Long = 100,
    private val impactThreshold: Float = 25f,
    private val impactWindowMs: Long = 1_000,
) {
    private var fallStart: Long? = null
    private var fallEnd: Long? = null

    /** 낙하가 확인되면 true. */
    fun feed(x: Float, y: Float, z: Float, t: Long): Boolean {
        val mag = sqrt(x * x + y * y + z * z)
        if (mag < freeFallThreshold) {
            if (fallStart == null) fallStart = t
            return false
        }
        val start = fallStart
        if (start != null) {
            if (t - start >= minFreeFallMs) fallEnd = t
            fallStart = null
        }
        val end = fallEnd ?: return false
        if (t - end > impactWindowMs) {
            fallEnd = null
            return false
        }
        if (mag >= impactThreshold) {
            fallEnd = null
            return true
        }
        return false
    }
}
