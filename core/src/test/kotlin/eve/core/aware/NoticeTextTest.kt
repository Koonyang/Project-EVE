package eve.core.aware

import eve.core.call.CallFollowUps
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class NoticeTextTest {
    @Test fun scrubsAllNames() {
        val out = NoticeText.scrub("민수: 김지은이랑 토요일 3시에 봐", listOf("민수", "김지은", "동창회방"))
        assertFalse(out.contains("민수") || out.contains("김지은"))
        assertTrue(out.contains(CallFollowUps.PARTY))
    }
    @Test fun ignoresOneCharName() = assertEquals("나 내일 가", NoticeText.scrub("나 내일 가", listOf("나")))
    @Test fun longestFirst() = assertFalse(NoticeText.scrub("김민수 왔어", listOf("민수", "김민수")).contains("김"))

    @Test fun spamSenderOncePerSender() {
        val d = NoticeDedup()
        assertFalse(d.seenMessage("p", "1588-0000", "광고1"))
        assertFalse(d.seenSpamSender("p", "1588-0000"))
        assertFalse(d.seenMessage("p", "1588-0000", "광고1\n광고2"))
        assertTrue(d.seenSpamSender("p", "1588-0000"))
    }
    @Test fun sameMessageOnce() { val d = NoticeDedup(); assertFalse(d.seenMessage("p", "a", "b")); assertTrue(d.seenMessage("p", "a", "b")) }
}
