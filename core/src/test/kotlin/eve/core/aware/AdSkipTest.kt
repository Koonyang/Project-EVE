package eve.core.aware

import eve.core.aware.AdSkip.Verdict.NO
import eve.core.aware.AdSkip.Verdict.PRESS
import eve.core.aware.AdSkip.Verdict.WAIT
import eve.core.aware.AdSkipTries.How.CLICK
import eve.core.aware.AdSkipTries.How.STOP
import eve.core.aware.AdSkipTries.How.TOUCH
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AdSkipTest {
    @Test fun waitsWhileCountingDown() {
        assertEquals(WAIT, AdSkip.byId(listOf(null, "5")))
        assertEquals(WAIT, AdSkip.byId(listOf("3초 후 건너뛰기")))
        assertEquals(PRESS, AdSkip.byId(listOf(null, "건너뛰기")))
        assertEquals(PRESS, AdSkip.byId(emptyList()))
    }

    @Test fun adLabelsArePressed() {
        for (s in listOf("광고 건너뛰기", " 광고  건너뛰기 ", "이 광고 건너뛰기", "Skip ad", "Skip Ads"))
            assertEquals(PRESS, AdSkip.byLabel(s) { false }, s)
    }

    @Test fun plainSkipNeedsAnAdOnScreen() {
        for (s in listOf("건너뛰기", "Skip")) {
            assertEquals(PRESS, AdSkip.byLabel(s) { true }, s)
            assertEquals(NO, AdSkip.byLabel(s) { false }, s)
        }
    }

    @Test fun titlesAndOtherButtonsAreLeftAlone() {
        for (s in listOf(null, "", "유튜브 광고 건너뛰기 꿀팁", "다음 챕터로 건너뛰기", "5초 후 건너뛰기", "How to skip ads on YouTube"))
            assertEquals(NO, AdSkip.byLabel(s) { true }, "$s")
    }

    @Test fun adMarks() {
        for (s in listOf("광고", "광고 · 0:15", "광고 1/2", "Sponsored", "스폰서 · 1/2")) assertTrue(AdSkip.isAdMark(s), s)
        for (s in listOf(null, "광고천재 이야기", "내가 광고를 만든 방법")) assertFalse(AdSkip.isAdMark(s), "$s")
    }

    @Test fun bigAreaIsNotTheButton() {
        val text = intArrayOf(800, 500, 950, 540)
        assertTrue(AdSkip.wraps(text, intArrayOf(770, 480, 1040, 560)))
        assertFalse(AdSkip.wraps(text, intArrayOf(0, 100, 1080, 700)))
    }

    @Test fun triesAlternateThenStopUntilGone() {
        val t = AdSkipTries(max = 3)
        assertEquals(listOf(CLICK, TOUCH, CLICK, STOP, STOP), List(5) { t.next() })
        t.gone()
        assertEquals(CLICK, t.next())
    }
}
