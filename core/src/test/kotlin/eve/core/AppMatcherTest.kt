package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class AppMatcherTest {
    private val kakao = AppEntry("카카오톡", "com.kakao.talk")
    private val kmap = AppEntry("카카오맵", "net.daum.android.map")
    private val yt = AppEntry("YouTube", "com.google.android.youtube")
    private val settings = AppEntry("설정", "com.android.settings")
    private val apps = listOf(kmap, kakao, yt, settings)

    @Test fun exact() = assertEquals(kakao, matchApp("카카오톡", apps))
    @Test fun ignoresCaseAndSpaces() = assertEquals(yt, matchApp("you tube", apps))
    @Test fun prefixPrefersShorterThenListOrder() = assertEquals(kmap, matchApp("카카오", apps))
    @Test fun typoTolerance() = assertEquals(yt, matchApp("youtbe", apps))
    @Test fun noMatch() = assertNull(matchApp("넷플릭스", apps))
    @Test fun blankQuery() = assertNull(matchApp("  ", apps))
}
