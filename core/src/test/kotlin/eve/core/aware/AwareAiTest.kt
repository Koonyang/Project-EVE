package eve.core.aware

import eve.core.call.FollowUp
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AwareAiTest {
    private val today = LocalDate.of(2026, 12, 18)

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
    @Test fun promptWrapsBody() = assertTrue(AwareAi.noticeMessages("본문", LocalDateTime.of(2026, 12, 18, 9, 0)).last().content!!.contains("<본문>"))
    @Test fun screenPromptWrapsBody() = assertTrue(AwareAi.screenMessages("화면", LocalDateTime.of(2026, 12, 18, 9, 0)).last().content!!.contains("<화면>"))
}
