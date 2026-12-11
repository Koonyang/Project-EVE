package eve.core.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** kaldi 호환 log-mel filterbank (16kHz, 25ms/10ms, povey 창). 화자 모델 입력용. */
object Fbank {
    private const val FRAME = 400
    private const val SHIFT = 160
    private const val NFFT = 512

    fun compute(samples: FloatArray, sampleRate: Int = 16000, numBins: Int = 80, normalize: Boolean = true): Array<FloatArray> {
        if (samples.size < FRAME) return emptyArray()
        val numFrames = 1 + (samples.size - FRAME) / SHIFT
        val window = DoubleArray(FRAME) { (0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1))).pow(0.85) }
        val banks = melBanks(sampleRate, numBins)
        val out = Array(numFrames) { FloatArray(numBins) }
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        for (f in 0 until numFrames) {
            val off = f * SHIFT
            var mean = 0.0
            for (i in 0 until FRAME) mean += samples[off + i] * 32768.0
            mean /= FRAME
            val x = DoubleArray(FRAME) { samples[off + it] * 32768.0 - mean }
            for (i in FRAME - 1 downTo 1) x[i] -= 0.97 * x[i - 1]
            x[0] -= 0.97 * x[0]
            re.fill(0.0); im.fill(0.0)
            for (i in 0 until FRAME) re[i] = x[i] * window[i]
            fft(re, im)
            for (m in 0 until numBins) {
                var e = 0.0
                val (start, weights) = banks[m]
                for (k in weights.indices) {
                    val b = start + k
                    e += weights[k] * (re[b] * re[b] + im[b] * im[b])
                }
                out[f][m] = ln(max(e, 1e-10)).toFloat()
            }
        }
        if (normalize) {
            for (m in 0 until numBins) {
                var s = 0.0
                for (row in out) s += row[m]
                val avg = (s / numFrames).toFloat()
                for (row in out) row[m] -= avg
            }
        }
        return out
    }

    private fun mel(f: Double) = 1127.0 * ln(1.0 + f / 700.0)

    /** 각 멜 bin의 (시작 FFT bin, 가중치들). */
    private fun melBanks(sampleRate: Int, numBins: Int): List<Pair<Int, DoubleArray>> {
        val lowMel = mel(20.0)
        val highMel = mel(sampleRate / 2.0)
        val delta = (highMel - lowMel) / (numBins + 1)
        val half = NFFT / 2
        return (0 until numBins).map { m ->
            val left = lowMel + m * delta
            val center = left + delta
            val right = center + delta
            val weights = DoubleArray(half + 1)
            var first = -1; var last = -1
            for (k in 0..half) {
                val mk = mel(k.toDouble() * sampleRate / NFFT)
                val w = when {
                    mk > left && mk <= center -> (mk - left) / (center - left)
                    mk > center && mk < right -> (right - mk) / (right - center)
                    else -> 0.0
                }
                weights[k] = w
                if (w > 0) { if (first < 0) first = k; last = k }
            }
            if (first < 0) 0 to DoubleArray(0) else first to weights.copyOfRange(first, last + 1)
        }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
