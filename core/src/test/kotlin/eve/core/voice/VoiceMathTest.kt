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

    @Test fun `skip breaks streak like disallowed feed`() {
        val m = WakeMatcher(listOf(t))
        assertFalse(m.feed(t)); m.skip(); assertFalse(m.feed(t)); assertTrue(m.feed(t))
    }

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

class VoiceGateTest {
    private fun tone(amp: Double, hz: Double = 150.0) =
        ShortArray(1280) { (amp * sin(2 * PI * hz * it / 16000.0)).toInt().toShort() }

    private fun noise(amp: Int, seed: Int): ShortArray {
        val r = java.util.Random(seed.toLong())
        return ShortArray(1280) { (r.nextGaussian() * amp).toInt().toShort() }
    }

    @Test fun breathLikeNoiseStaysClosed() {
        val g = VoiceGate()
        repeat(20) { g.feed(noise(30, it)) }
        repeat(10) { g.feed(noise(2000, 100 + it)) } // 크게 숨 쉬는 소리(비주기)
        assertFalse(g.open)
    }

    @Test fun voicedSpeechOpens() {
        val g = VoiceGate()
        repeat(20) { g.feed(noise(30, it)) }
        repeat(3) { g.feed(tone(3000.0)) }
        assertTrue(g.open)
    }

    @Test fun quietToneBelowFloorStaysClosed() {
        val g = VoiceGate()
        repeat(20) { g.feed(noise(30, it)) }
        repeat(5) { g.feed(tone(50.0)) }
        assertFalse(g.open)
    }

    @Test fun `calm only after a second of quiet`() {
        val g = VoiceGate()
        repeat(11) { g.feed(noise(30, it)) }
        assertFalse(g.calm)
        g.feed(noise(30, 11))
        assertTrue(g.calm)
        g.feed(tone(3000.0))
        assertFalse(g.calm)
        repeat(12) { g.feed(noise(30, 20 + it)) }
        assertTrue(g.calm)
    }

    @Test fun matcherIgnoresWhenNotAllowed() {
        val t = floatArrayOf(1f, 0f, 0f)
        val m = WakeMatcher(listOf(t))
        repeat(5) { assertFalse(m.feed(t, allowed = false)) }
        assertFalse(m.feed(t)); assertTrue(m.feed(t))
    }
}

class ChunkBacklogTest {
    private fun chunk(i: Int) = ShortArray(4) { (i * 4 + it).toShort() }
    private fun input(i: Int) = FloatArray(6) { maxOf(0, i * 4 - 2 + it).toFloat() }
    private fun check(expected: List<Int>, actual: List<FloatArray>) =
        assertEquals(expected.map { input(it).toList() }, actual.map { it.toList() })

    @Test fun `drained every chunk carries previous context`() {
        val b = ChunkBacklog(keep = 3, context = 2)
        for (i in 0 until 5) { b.add(chunk(i)); check(listOf(i), b.drain()) }
    }

    @Test fun `quiet stretch keeps only recent chunks with right context`() {
        val b = ChunkBacklog(keep = 3, context = 2)
        for (i in 0 until 8) b.add(chunk(i))
        check(listOf(5, 6, 7), b.drain())
        assertTrue(b.drain().isEmpty())
        b.add(chunk(8))
        check(listOf(8), b.drain())
    }

    @Test fun `caller may reuse its buffer`() {
        val b = ChunkBacklog(keep = 3, context = 2)
        val buf = ShortArray(4)
        for (i in 0 until 3) { chunk(i).copyInto(buf); b.add(buf) }
        check(listOf(0, 1, 2), b.drain())
    }

    @Test fun `reset forgets audio`() {
        val b = ChunkBacklog(keep = 3, context = 2)
        b.add(chunk(5)); b.reset(); b.add(chunk(0))
        check(listOf(0), b.drain())
    }
}
