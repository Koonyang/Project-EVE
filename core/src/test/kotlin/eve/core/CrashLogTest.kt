package eve.core

import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CrashLogTest {
    private val at = ZonedDateTime.parse("2026-12-25T10:00+09:00[Asia/Seoul]")

    @Test fun keepsCauseAndHidesNumbers() {
        val e = IllegalStateException("전화 010-1234-5678", RuntimeException("뿌리 원인"))
        val out = CrashLog.format(at, "0.2.1", "폰", "main", e, listOf("도구 호출: call"))
        assertTrue(out.startsWith("2026-12-25 10:00:00 · 빌레 0.2.1 · 폰"))
        assertTrue("뿌리 원인" in out && "CrashLogTest" in out && "도구 호출: call" in out)
        assertFalse("1234-5678" in out)
    }

    @Test fun longTraceKeepsBothEnds() {
        val out = CrashLog.formatExit(at, "1", "폰", "앞", "가\n".repeat(20_000) + "뒤")
        assertTrue(out.length < 13_000 && "앞" in out && out.endsWith("뒤"))
    }

    @Test fun recentKeepsNewest() {
        val r = RecentLines(2)
        listOf("a", "b", "c").forEach(r::add)
        assertEquals(listOf("b", "c"), r.all())
    }
}
