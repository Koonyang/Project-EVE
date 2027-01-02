package eve.core.ride

import kotlin.math.sqrt

/**
 * 가속도로 지하철이 역에 선 횟수를 센다. 달릴 때의 떨림이 한동안 가라앉았다가 다시 시작하면 한 역이다.
 * 역 사이에 잠깐 선 것도 셀 수 있어서 [RideTracker]는 이 수를 깨우는 때를 앞당기는 데만 쓴다.
 */
class StationCounter {
    var count = 0; private set
    private var start = 0L
    private var n = 0
    private var sum = 0.0
    private var squares = 0.0
    /** 달릴 때의 떨림 크기. 노선과 폰을 둔 자리마다 달라서 배운다. */
    private var running = 0.0
    private var quiet = 0
    private var busy = 0
    private var stopped = false

    fun add(tMs: Long, x: Float, y: Float, z: Float) {
        if (n == 0) start = tMs
        val m = sqrt((x * x + y * y + z * z).toDouble())
        sum += m; squares += m * m; n++
        if (tMs - start < 1_000) return
        val mean = sum / n
        second(sqrt((squares / n - mean * mean).coerceAtLeast(0.0)))
        n = 0; sum = 0.0; squares = 0.0
    }

    /** 1초 동안의 떨림. */
    private fun second(shake: Double) {
        val still = shake < maxOf(FLOOR, running * 0.4)
        if (still) { quiet++; if (quiet >= 3) busy = 0 } else { busy++; if (busy >= 3) quiet = 0 }
        if (!still && shake < HANDLING) running = if (running == 0.0) shake else running * 0.95 + shake * 0.05
        riding = if (!still && shake < HANDLING) riding + 1 else if (shake >= HANDLING) 0 else riding
        if (!stopped && riding >= GO_SEC) gone = true // 이미 달리는 중에 세기 시작했다
        if (!stopped && quiet >= STOP_SEC && running > 0) stopped = true
        if (stopped && busy >= GO_SEC) { stopped = false; if (gone) count++; gone = true; riding = 0 }
    }

    /** 처음 떠나는 것은 지나온 역이 아니다. */
    private var gone = false
    private var riding = 0

    private companion object {
        const val FLOOR = 0.03
        /** 이보다 크면 사람이 폰을 만지거나 걷는 것이다. */
        const val HANDLING = 1.5
        const val STOP_SEC = 12
        const val GO_SEC = 20
    }
}
