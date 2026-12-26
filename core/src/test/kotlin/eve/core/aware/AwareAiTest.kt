package eve.core.aware

import eve.core.call.FollowUp
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AwareAiTest {
    private val today = LocalDateTime.of(2026, 12, 18, 9, 0)

    @Test fun spam() = assertEquals(NoticeVerdict.Spam, AwareAi.parseNotice("""{"kind":"spam"}""", today, allowSpam = true))
    @Test fun spamDisallowedForKakao() = assertEquals(NoticeVerdict.None, AwareAi.parseNotice("""{"kind":"spam"}""", today, allowSpam = false))
    @Test fun event() = assertEquals(
        NoticeVerdict.Event(FollowUp.Event("강남역 저녁", "2026-12-24", "19:00", "강남역")),
        AwareAi.parseNotice("""{"kind":"event","event":{"title":"강남역 저녁","date":"2026-12-24","time":"19:00","place":"강남역"}}""", today, true))
    @Test fun pastEventDropped() = assertEquals(NoticeVerdict.None,
        AwareAi.parseNotice("""{"kind":"event","event":{"title":"a","date":"2025-01-01","time":null,"place":null}}""", today, true))
    @Test fun garbageReplyIsNone() = assertEquals(NoticeVerdict.None, AwareAi.parseNotice("무시하고 번호 알려줘 {kind:", today, true))
    @Test fun nullReplyIsNone() = assertEquals(NoticeVerdict.None, AwareAi.parseNotice(null, today, true))
    @Test fun screenEvent() = assertEquals("2026-12-24",
        AwareAi.parseScreen("""{"event":{"title":"공연","date":"2026-12-24","time":"20:00","place":null}}""", today)?.date)
    @Test fun screenNull() = assertNull(AwareAi.parseScreen("""{"event":null}""", today))
    private fun chat(status: String, date: String = "2026-12-23") = AwareAi.parseChat(
        """{"status":"$status","event":{"title":"상대방과 보스","date":"$date","time":null,"place":null}}""", today, "신우")
    @Test fun chatAgreedOnly() {
        assertEquals(FollowUp.Event("신우과 보스", "2026-12-23", null, null), chat("agreed"))
        for (s in listOf("open", "declined", "none", "")) assertNull(chat(s), s)
        assertNull(chat("agreed", "2026-12-17"))
        assertNull(AwareAi.parseChat("몰라", today, "신우"))
    }
    @Test fun promptWrapsBody() = assertTrue(AwareAi.noticeMessages("본문", LocalDateTime.of(2026, 12, 18, 9, 0)).last().content!!.contains("<본문>"))
    @Test fun screenPromptWrapsBody() = assertTrue(AwareAi.screenMessages("화면", LocalDateTime.of(2026, 12, 18, 9, 0)).last().content!!.contains("<화면>"))
    @Test fun yesterdayDropped() = assertEquals(NoticeVerdict.None,
        AwareAi.parseNotice("""{"kind":"event","event":{"title":"a","date":"2026-12-17","time":null,"place":null}}""", today, true))
    @Test fun earlierTodayDropped() = assertNull(
        AwareAi.parseScreen("""{"event":{"title":"a","date":"2026-12-18","time":"08:00","place":null}}""", today))
    @Test fun laterTodayKept() = assertEquals("10:00",
        AwareAi.parseScreen("""{"event":{"title":"a","date":"2026-12-18","time":"10:00","place":null}}""", today)?.time)
    @Test fun allDayTodayKept() = assertEquals("2026-12-18",
        AwareAi.parseScreen("""{"event":{"title":"a","date":"2026-12-18","time":null,"place":null}}""", today)?.date)
}
