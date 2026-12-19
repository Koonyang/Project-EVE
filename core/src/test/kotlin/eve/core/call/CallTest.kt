package eve.core.call

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class RedactorTest {
    private fun r(s: String) = Redactor.redact(s)

    @Test fun phone() = assertEquals("번호는 [전화번호]이야", r("번호는 010-1234-5678이야"))
    @Test fun phoneNoDash() = assertEquals("[전화번호] 로", r("01012345678 로"))
    @Test fun rrn() = assertEquals("[주민번호]", r("900101-1234567"))
    @Test fun card() = assertEquals("카드 [카드번호]", r("카드 1234 5678 9012 3456"))
    @Test fun email() = assertEquals("[이메일]로", r("a.b@ex.com로"))
    @Test fun account() = assertEquals("계좌 [번호]", r("계좌 110-234-567890"))
    @Test fun spoken() = assertTrue("[번호]" in r("공일공 일이삼사 오육칠팔로 해"))
    @Test fun secret() {
        val out = r("비밀번호는 4829야 인증번호 123456")
        assertFalse(out.contains("4829")); assertFalse(out.contains("123456"))
    }
    @Test fun keepsDatesTimesMoney() {
        val s = "2026-03-02 오후 3시 30분에 50,000원, 3월 2일"
        assertEquals(s, r(s))
    }
}

class CallRecordingTest {
    @Test fun samsung() {
        assertTrue(CallRecording.isCallRecording("Recordings/Call/", "통화 녹음 엄마_241215_143022.m4a"))
        assertEquals(Counterpart.Name("엄마"), CallRecording.counterpart("통화 녹음 엄마_241215_143022.m4a"))
    }
    @Test fun number() = assertEquals(Counterpart.Number("01012345678"), CallRecording.counterpart("통화 녹음 010-1234-5678_241215_143022.m4a"))
    @Test fun notAudioOrOtherFolder() {
        assertFalse(CallRecording.isCallRecording("Recordings/Call/", "x.txt"))
        assertFalse(CallRecording.isCallRecording("Music/", "song.mp3"))
    }
    @Test fun empty() = assertEquals(Counterpart.Unknown, CallRecording.counterpart("통화 녹음 _241215_143022.m4a"))
}

class PcmChunksTest {
    @Test fun coversAllWithoutGaps() {
        val pcm = ShortArray(16000 * 70) { if ((it / 16000) % 20 == 19) 0 else 3000 }
        val parts = PcmChunks.split(pcm)
        assertEquals(0, parts.first().first)
        assertEquals(pcm.size - 1, parts.last().last)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        assertTrue(parts.all { it.count() <= 25 * 16000 })
    }
}

class CallFollowUpsTest {
    private val today = LocalDate.of(2026, 12, 16)

    @Test fun parsesAndFillsName() {
        val reply = """```json
            {"items":[{"type":"birthday","person":"상대방","date":"03-02"},
              {"type":"trip","to":"부산","from":"서울","date":"2026-12-20","mode":"bus"},
              {"type":"event","title":"저녁 약속","date":"2026-12-18","time":"7:00","place":null}]}```"""
        val out = CallFollowUps.parse(reply, today, "지수")
        assertEquals(FollowUp.Birthday("지수", 3, 2), out[0])
        assertEquals("12월 20일 부산 가는 버스 예약 알아볼까요?", CallFollowUps.question(out[1]))
        assertEquals("서울 부산 12월 20일 고속버스 예매", CallFollowUps.tripQuery(out[1] as FollowUp.Trip))
        assertEquals("07:00", (out[2] as FollowUp.Event).time)
    }

    @Test fun rejectsJunk() {
        val reply = """{"items":[{"type":"send_sms","to":"x"},{"type":"birthday","person":"a","date":"13-40"},
            {"type":"event","title":"x","date":"1999-01-01"},{"type":"trip","to":"<script>"}]}"""
        val out = CallFollowUps.parse(reply, today, "p")
        assertEquals(listOf<FollowUp>(FollowUp.Trip("script", null, null, null, TripMode.BUS)), out)
    }

    @Test fun asksWhenDestinationMissing() {
        val out = CallFollowUps.parse("""{"items":[{"type":"trip","date":"2026-12-24","mode":"bus"}]}""", today, "p")
        assertEquals(listOf<FollowUp>(FollowUp.Ask("12월 24일 버스 예약, 어디로 가세요?", "12월 24일 버스 이동", "p")), out)
    }

    @Test fun asksWhenEventDateMissing() {
        val out = CallFollowUps.parse("""{"items":[{"type":"event","title":"상대방이랑 저녁"}]}""", today, "지수")
        assertEquals(listOf<FollowUp>(FollowUp.Ask("'지수이랑 저녁' 언제예요?", "지수이랑 저녁", "지수")), out)
    }

    @Test fun aiAsk() {
        val out = CallFollowUps.parse("""{"items":[{"type":"ask","question":"어디로 가세요?","draft":"24일 버스"}]}""", today, "p")
        assertEquals(listOf<FollowUp>(FollowUp.Ask("어디로 가세요?", "24일 버스", "p")), out)
        assertEquals("어디로 가세요?", CallFollowUps.question(out[0]))
    }

    @Test fun answerHidesName() {
        val ask = FollowUp.Ask("'지수랑 저녁' 언제예요?", "지수랑 저녁", "지수")
        val body = CallFollowUps.answerMessages(ask, "지수가 금요일이래", java.time.LocalDateTime.of(2026, 12, 16, 9, 0)).joinToString { it.content.orEmpty() }
        assertTrue("지수" !in body)
    }

    @Test fun garbage() = assertTrue(CallFollowUps.parse("몰라", today, "p").isEmpty())

    @Test fun capsItems() {
        val many = (1..9).joinToString(",") { """{"type":"trip","to":"곳$it"}""" }
        assertEquals(3, CallFollowUps.parse("""{"items":[$many]}""", today, "p").size)
    }

    @Test fun promptFencesTranscript() {
        val m = CallFollowUps.messages("x".repeat(20000), LocalDateTime.of(2026, 12, 16, 9, 0))
        assertTrue(m[0].content!!.contains("지시"))
        assertTrue(m[1].content!!.length < CallFollowUps.MAX_TRANSCRIPT + 100)
    }
}
