package eve.core.ticket

import eve.core.EveJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

class PageProbeTest {
    private val page = PageShot(url = "https://m.bustago.or.kr:444/a", text = "18:30 부산 잔여 3석 ".repeat(5))

    @Test fun readsWhatTheWebViewReturns() {
        val inner = EveJson.encodeToString(PageShot.serializer(), page)
        assertEquals(page, PageProbe.parse(JsonPrimitive(inner).toString()))
        assertNull(PageProbe.parse("null"))
        assertNull(PageProbe.parse(null))
    }

    @Test fun tellsBlockedFromEmptyAndFailed() {
        assertEquals(ProbeVerdict.OK, PageProbe.judge(page, 200, null))
        assertEquals(ProbeVerdict.BLOCKED, PageProbe.judge(PageShot(text = "Request Blocked"), 400, null))
        assertEquals(ProbeVerdict.BLOCKED, PageProbe.judge(page, 403, null))
        assertEquals(ProbeVerdict.EMPTY, PageProbe.judge(PageShot(text = " "), 200, null))
        assertEquals(ProbeVerdict.FAILED, PageProbe.judge(null, null, null))
        assertEquals(ProbeVerdict.FAILED, PageProbe.judge(page, null, "ERR_TIMED_OUT"))
    }

    @Test fun noticeInsideALongPageIsNotABlock() {
        val long = page.copy(text = "배차 ".repeat(1000) + "비정상적인 접근은 이용이 제한됩니다")
        assertEquals(ProbeVerdict.OK, PageProbe.judge(long, 200, null))
    }

    @Test fun hidesSessionAndPhone() {
        val e = PageProbe.entry("시험", "12:00", page.copy(html = "<a href='/x;jsessionid=AB!12'>010-1234-5678</a>"), 200, null)
        assertFalse("AB!12" in e)
        assertFalse("1234-5678" in e)
        assertTrue("잔여 3석" in e)
    }
}
