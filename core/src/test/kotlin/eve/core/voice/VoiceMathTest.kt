package eve.core.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class WakeMatcherTest {
    private val t = floatArrayOf(1f, 0f, 0f)
    private val other = floatArrayOf(0f, 1f, 0f)

    @Test fun triggersAfterConsecutive() {
        val m = WakeMatcher(listOf(t))
        assertFalse(m.feed(t))
        assertTrue(m.feed(t))
    }

    @Test fun nonConsecutiveDoesNotTrigger() {
        val m = WakeMatcher(listOf(t))
        assertFalse(m.feed(t)); assertFalse(m.feed(other)); assertFalse(m.feed(t))
    }

    @Test fun ignoresDissimilar() {
        val m = WakeMatcher(listOf(t))
        repeat(10) { assertFalse(m.feed(other)) }
    }

    @Test fun cooldownAfterTrigger() {
        val m = WakeMatcher(listOf(t))
        m.feed(t); assertTrue(m.feed(t))
        repeat(25) { assertFalse(m.feed(t), "cooldown $it") }
        assertFalse(m.feed(t))
        assertTrue(m.feed(t))
    }

    @Test fun pickTemplateMaxEnergy() {
        val w = listOf(floatArrayOf(1f), floatArrayOf(2f), floatArrayOf(3f))
        assertEquals(2f, pickTemplate(w, listOf(0.1f, 0.9f, 0.5f))[0])
    }

    @Test fun cosineOfSameIsOne() = assertEquals(1f, cosine(floatArrayOf(3f, 4f), floatArrayOf(6f, 8f)), 1e-5f)
}

class FbankTest {
    private fun tone(hz: Double, seconds: Double = 1.0) =
        FloatArray((16000 * seconds).toInt()) { (0.5 * sin(2 * PI * hz * it / 16000)).toFloat() }

    @Test fun fbankShape() {
        val f = Fbank.compute(tone(440.0))
        assertEquals(98, f.size)
        assertEquals(80, f[0].size)
    }

    @Test fun fbankMeanNormalized() {
        val f = Fbank.compute(tone(440.0))
        for (j in 0 until 80) assertTrue(abs(f.map { it[j] }.average()) < 1e-4, "bin $j")
    }

    @Test fun fbankToneLandsInRightBin() {
        val f = Fbank.compute(tone(1000.0), normalize = false)
        val row = f[50]
        val argmax = row.indices.maxBy { row[it] }
        assertTrue(argmax in 26..28, "argmax=$argmax")
    }

    @Test fun shortAudioGivesNoFrames() = assertEquals(0, Fbank.compute(FloatArray(100)).size)
}

class SpeakerVerifierTest {
    @Test fun meanEmbeddingIsUnitLength() {
        val m = meanEmbedding(listOf(floatArrayOf(3f, 0f), floatArrayOf(0f, 4f)))
        assertEquals(1f, sqrt(m.sumOf { (it * it).toDouble() }).toFloat(), 1e-5f)
    }

    @Test fun verifierAcceptsSame() = assertTrue(SpeakerVerifier(floatArrayOf(1f, 0f)).verify(floatArrayOf(2f, 0.1f)))
    @Test fun verifierRejectsOrthogonal() = assertFalse(SpeakerVerifier(floatArrayOf(1f, 0f)).verify(floatArrayOf(0f, 1f)))
}
