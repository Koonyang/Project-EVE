package eve.core.voice

import eve.core.voice.Utterance.State
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class UtteranceTest {
    private val loud = shortArrayOf(9, 9)
    private val calm = shortArrayOf(0, 0)
    private fun utterance(wait: Int = 50) = Utterance(wait) { it[0] > 5 }
    private fun Utterance.feed(n: Int, c: ShortArray): State = List(n) { feed(c) }.last()

    @Test fun silenceGivesUpAfterWaiting() {
        val u = utterance(wait = 50)
        assertEquals(State.LISTENING, u.feed(49, calm))
        assertEquals(State.NO_SPEECH, u.feed(calm))
        assertNull(u.pcm())
    }

    /** 이름 끝자락 같은 짧은 소리는 말로 치지 않는다. */
    @Test fun shortNoiseIsNotSpeech() {
        val u = utterance(wait = 50)
        u.feed(3, loud)
        assertEquals(State.NO_SPEECH, u.feed(47, calm))
        assertNull(u.pcm())
    }

    @Test fun endsAfterOneSecondOfQuiet() {
        val u = utterance()
        u.feed(4, loud)
        assertEquals(State.LISTENING, u.feed(11, calm))
        assertEquals(State.DONE, u.feed(calm))
        assertEquals(32, u.pcm()!!.size)
    }

    @Test fun pauseInsideSpeechDoesNotCut() {
        val u = utterance()
        u.feed(4, loud); u.feed(11, calm)
        assertEquals(State.LISTENING, u.feed(loud))
        assertEquals(State.LISTENING, u.feed(11, calm))
        assertEquals(State.DONE, u.feed(calm))
    }

    @Test fun endlessNoiseStops() {
        val u = utterance()
        assertEquals(State.LISTENING, u.feed(189, loud))
        assertEquals(State.DONE, u.feed(loud))
    }

    @Test fun ringKeepsLatest() {
        val r = SoundRing(5)
        r.add(shortArrayOf(1, 2, 3))
        assertContentEquals(shortArrayOf(0, 1, 2, 3), r.last(4))
        r.add(shortArrayOf(4, 5, 6, 7))
        assertContentEquals(shortArrayOf(4, 5, 6, 7), r.last(4))
        assertContentEquals(shortArrayOf(3, 4, 5, 6, 7), r.last(5))
    }
}
