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

    // 한글 이름 ↔ 영어 라벨
    @Test fun koreanAliasFindsEnglishLabel() = assertEquals(yt, matchApp("유튜브", apps))
    @Test fun koreanAliasWithSpaces() = assertEquals(yt, matchApp("유 튜 브", apps))
    @Test fun aliasTolerantTypo() = assertEquals(yt, matchApp("유투브", apps))
    @Test fun englishQueryFindsKoreanLabelViaAlias() =
        assertEquals(kakao, matchApp("kakaotalk", apps))
    @Test fun packageNameSegment() =
        assertEquals(AppEntry("림버스", "com.projectmoon.limbus"), matchApp("limbus", apps + AppEntry("림버스", "com.projectmoon.limbus")))

    // 못 찾았을 때: AI가 다시 고를 수 있게 설치된 앱 이름을 돌려준다
    @Test fun notFoundListsInstalledLabels() {
        val limbus = AppEntry("Limbus Company", "com.projectmoon.limbus")
        val msg = appNotFound("림버스 컴퍼이", apps + limbus)
        kotlin.test.assertTrue("Limbus Company" in msg)
        kotlin.test.assertTrue("YouTube" in msg)
        kotlin.test.assertTrue("다시" in msg)
    }
}
