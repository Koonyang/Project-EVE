package eve.core.call

import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SirenTest {
    private val wave = Siren.wave()
    /** [from]초부터 0.1초 동안의 대략적인 주파수(0을 위로 지나는 횟수). */
    private fun hz(from: Double): Int {
        val a = (from * Siren.SAMPLE_RATE).toInt()
        return (a until a + Siren.SAMPLE_RATE / 10 - 1).count { wave[it] < 0 && wave[it + 1] >= 0 } * 10
    }

    @Test fun risesAndFallsLoudly() {
        assertTrue(hz(0.0) in 700..1000)
        assertTrue(hz(0.45) in 2000..2300)
        assertTrue(hz(0.9) in 700..1000)
        assertTrue(wave.max() > 32_000 && wave.min() < -32_000)
    }

    @Test fun loopsWithoutClick() {
        val biggestStep = (1 until wave.size).maxOf { abs(wave[it] - wave[it - 1]) }
        assertTrue(abs(wave.first() - wave.last()) <= biggestStep)
    }
}
