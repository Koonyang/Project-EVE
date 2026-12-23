package eve.core.interpret

import eve.core.ChatApiException
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class InterpretStateTest {
    private val start = InterpretState(InterpretLang.EN)
    private fun InterpretState.say(who: Side, src: String, out: String): InterpretState {
        val t = tap(who)
        return t.ready(t.job).heard(t.job, src).translated(t.job, out).spoken(t.job)
    }

    @Test fun fullTurn() {
        var s = start.tap(Side.ME)
        val j = s.job
        val phases = mutableListOf(s.phase)
        s = s.ready(j); phases += s.phase
        s = s.heard(j, "안녕하세요"); phases += s.phase
        s = s.translated(j, "Hello"); phases += s.phase
        s = s.spoken(j); phases += s.phase
        assertEquals(listOf(Phase.PREPARING, Phase.LISTENING, Phase.TRANSLATING, Phase.SPEAKING, Phase.IDLE), phases)
        assertEquals(listOf(Turn(InterpretLang.KO, "안녕하세요", "Hello")), s.turns)
    }

    @Test fun otherSideReversesLanguages() {
        val s = start.tap(Side.OTHER)
        assertEquals(InterpretLang.EN to InterpretLang.KO, s.from to s.to)
    }

    @Test fun speakOffSkipsSpeaking() {
        val t = start.copy(speakOn = false).tap(Side.ME)
        assertEquals(Phase.IDLE, t.heard(t.job, "a").translated(t.job, "b").phase)
    }

    @Test fun tapWhileBusyStops() {
        val a = start.tap(Side.ME)
        val b = a.ready(a.job)
        val c = b.heard(a.job, "a")
        val d = c.translated(a.job, "b")
        for (s in listOf(a, b, c, d)) for (who in Side.entries) assertEquals(Phase.IDLE, s.tap(who).phase, "$s")
    }

    @Test fun lateResultIgnored() {
        val a = start.tap(Side.ME).let { it.heard(it.job, "a") }
        for (s in listOf(a.tap(Side.ME), a.switchTo(InterpretLang.JA))) {
            assertEquals(s, s.translated(a.job, "늦음"))
            assertEquals(s, s.fail(a.job, InterpretError.FAILED))
            assertEquals(s, s.heard(a.job, "늦음"))
        }
    }

    @Test fun editReplacesMyLastTurn() {
        val s = start.say(Side.ME, "엄마 한태", "bad").say(Side.OTHER, "What?", "네?")
        val e = s.edit(" 엄마한테 ")
        assertEquals(Phase.TRANSLATING, e.phase)
        assertEquals(Side.ME, e.side)
        assertEquals("엄마한테", e.source)
        val done = e.translated(e.job, "to mom")
        assertEquals(listOf(Turn(InterpretLang.KO, "엄마한테", "to mom"), Turn(InterpretLang.EN, "What?", "네?")), done.turns)
        assertEquals(s, s.edit("  "))
        assertEquals(start, start.edit("뭐"))
    }

    @Test fun contextForEditExcludesOldAndLaterTurns() {
        val s = start.say(Side.ME, "1", "a").say(Side.ME, "2", "b").say(Side.OTHER, "3", "c")
        assertEquals(listOf("1"), s.edit("둘").context.map { it.source })
        assertEquals(3, s.tap(Side.ME).context.size)
    }

    @Test fun failShowsOnSpeakerSide() {
        val t = start.tap(Side.OTHER)
        val f = t.misheard(t.job, InterpretError.NOT_HEARD)
        assertEquals(Triple(Phase.IDLE, Side.OTHER, InterpretError.NOT_HEARD), Triple(f.phase, f.side, f.error))
        assertNull(f.tap(Side.ME).error)
    }

    @Test fun lateRecognizerErrorDoesNotBreakTranslation() {
        val t = start.tap(Side.ME)
        val translating = t.heard(t.job, "a")
        val speaking = translating.translated(t.job, "b")
        for (s in listOf(translating, speaking)) assertEquals(s, s.misheard(t.job, InterpretError.NOT_HEARD))
        // 번역 실패는 번역 중에만 뜻이 있다.
        for (s in listOf(t, speaking)) assertEquals(s, s.fail(t.job, InterpretError.FAILED))
    }

    @Test fun failedEditKeepsOldTurn() {
        val s = start.say(Side.ME, "a", "b")
        val e = s.edit("c")
        assertEquals(s.turns, e.fail(e.job, InterpretError.NETWORK).turns)
        // 실패한 편집이 다음 말에 영향을 주지 않는다.
        assertEquals(2, e.fail(e.job, InterpretError.NETWORK).say(Side.ME, "x", "y").turns.size)
        assertEquals(2, e.tap(Side.ME).say(Side.ME, "x", "y").turns.size)
    }

    @Test fun switchClearsContext() {
        val s = start.say(Side.ME, "a", "b").switchTo(InterpretLang.ZH)
        assertEquals(emptyList(), s.turns)
        assertEquals(Phase.IDLE to InterpretLang.ZH, s.phase to s.other)
    }

    @Test fun mapsFailures() {
        for (e in listOf(1, 2)) assertEquals(InterpretError.NETWORK, recognizerFailure(e))
        for (e in listOf(6, 7)) assertEquals(InterpretError.NOT_HEARD, recognizerFailure(e))
        // 언어 미지원, 권한 없음, 인식기 없음: 다시 눌러도 안 된다.
        for (e in listOf(12, 13, 9, -1)) assertEquals(InterpretError.CANNOT_LISTEN, recognizerFailure(e))
        for (e in listOf(3, 4, 5, 8)) assertEquals(InterpretError.NOT_HEARD, recognizerFailure(e))
        assertEquals(InterpretError.QUOTA, translateFailure(ChatApiException("한도", code = 429)))
        assertEquals(InterpretError.NETWORK, translateFailure(ChatApiException("연결", cause = IOException())))
        assertEquals(InterpretError.FAILED, translateFailure(ChatApiException("서버", code = 500)))
        assertEquals(InterpretError.FAILED, translateFailure(EmptyTranslation()))
    }
}
