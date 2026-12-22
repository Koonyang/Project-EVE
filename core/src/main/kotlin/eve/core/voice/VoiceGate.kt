package eve.core.voice

import kotlin.math.sqrt

/**
 * 숨소리·옷 스치는 소리 같은 비음성 잡음에 호출이 반응하지 않도록 거르는 문.
 * 80ms 청크마다 [feed]: 주변 소음 바닥을 따라가며, 소음보다 충분히 크고(에너지)
 * 성대가 울리는 주기성(유성음)이 있는 청크를 센다. 최근 [window]청크 안에
 * 그런 청크가 [minVoiced]개 이상이면 열린다.
 */
class VoiceGate(
    private val snr: Float = 3f,
    private val minRms: Float = 250f,
    private val minPeriodicity: Float = 0.5f,
    private val window: Int = 14,
    private val minVoiced: Int = 3,
    private val sampleRate: Int = 16_000,
) {
    private var floor = -1f
    private val recent = ArrayDeque<Boolean>()
    private var quiet = 0

    /** 1초쯤 큰 소리가 없었는지. 이때는 마이크를 띄엄띄엄 읽어도 된다(배터리). */
    val calm: Boolean get() = quiet >= CALM_CHUNKS

    /** 마지막 청크가 유성음 말소리였는지. */
    var lastVoiced = false
        private set

    fun feed(chunk: ShortArray): Boolean {
        val rms = rms(chunk)
        if (floor < 0f) floor = rms
        val loud = rms >= maxOf(minRms, floor * snr)
        quiet = if (loud) 0 else minOf(quiet + 1, CALM_CHUNKS)
        lastVoiced = loud && periodicity(chunk) >= minPeriodicity
        // 소음 바닥: 내려갈 땐 빨리, 올라갈 땐(말소리 포함) 천천히.
        floor = if (rms < floor) floor * 0.8f + rms * 0.2f else floor * 0.995f + rms * 0.005f
        recent.addLast(lastVoiced)
        if (recent.size > window) recent.removeFirst()
        return open
    }

    val open: Boolean get() = recent.count { it } >= minVoiced

    /** 현재 소음 바닥 기준으로 이 청크가 말소리 크기인지(유성음 여부 무관). */
    fun isLoud(chunk: ShortArray): Boolean = rms(chunk) >= maxOf(minRms, floor.coerceAtLeast(0f) * snr)

    fun reset() {
        recent.clear()
        quiet = 0
        lastVoiced = false
    }

    private fun rms(x: ShortArray): Float {
        var s = 0.0
        for (v in x) s += v.toDouble() * v
        return sqrt(s / maxOf(1, x.size)).toFloat()
    }

    /** 70~400Hz 음높이 범위에서 정규화 자기상관 최댓값(0~1). */
    fun periodicity(x: ShortArray): Float {
        val minLag = sampleRate / 400
        val maxLag = minOf(sampleRate / 70, x.size / 2)
        var mean = 0.0
        for (v in x) mean += v
        mean /= x.size
        val d = DoubleArray(x.size) { x[it] - mean }
        var best = 0.0
        for (lag in minLag..maxLag) {
            var num = 0.0; var e1 = 0.0; var e2 = 0.0
            for (i in 0 until d.size - lag) {
                num += d[i] * d[i + lag]; e1 += d[i] * d[i]; e2 += d[i + lag] * d[i + lag]
            }
            if (e1 > 0 && e2 > 0) best = maxOf(best, num / sqrt(e1 * e2))
        }
        return best.toFloat()
    }

    private companion object {
        const val CALM_CHUNKS = 12
    }
}
