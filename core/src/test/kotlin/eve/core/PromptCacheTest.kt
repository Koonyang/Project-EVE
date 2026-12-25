package eve.core

import java.time.ZonedDateTime
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PromptCacheTest {
    /** 시각과 기억이 바뀌어도 앞부분은 그대로여야 서버가 캐시를 재사용한다. */
    @Test fun changingPartsComeLast() {
        fun p(t: String, m: String) = systemPrompt(ZonedDateTime.parse(t), java.util.Locale.KOREA, routines = "루틴", screenAgent = true, memoryBlock = m)
        val a = p("2026-12-25T10:00+09:00[Asia/Seoul]", "기억 하나")
        val b = p("2026-12-26T11:00+09:00[Asia/Seoul]", "다른 기억")
        assertTrue(a.commonPrefixWith(b).length > a.length - 200, "앞에서부터 같은 길이 ${a.commonPrefixWith(b).length}/${a.length}")
    }
}
