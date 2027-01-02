package eve.core.aware

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MarkedAdTest {
    @Test fun onlyTheLegalMarkAtTheFront() {
        for (t in listOf("(광고) 특가", "[Web발신]\n(광고)[가게] 할인", "[국제발신] [광고] 대출", "( 광고 )특가")) assertTrue(AwarePatterns.isMarkedAd(t), t)
        for (t in listOf("회의에서 (광고) 시안 보자", "광고 문의드려요", "[Web발신]\n택배 도착")) assertFalse(AwarePatterns.isMarkedAd(t), t)
    }
}
