package eve.core.calc

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class CalcTest {
    private fun f(s: String) = Calc.format(Calc.eval(s)!!)

    @Test fun arithmetic() {
        assertEquals("14", f("2+3*4"))
        assertEquals("20", f("(2+3)*4"))
        assertEquals("1,024", f("2^10"))
        assertEquals("0.3333333333", f("1/3"))
        assertEquals("6", f("12×3÷6"))
        assertEquals("-5", f("-2-3"))
        assertEquals("12", f("3x4"))
    }

    @Test fun hugeResultRejectedQuickly() {
        val t0 = System.nanoTime()
        assertNull(Calc.eval("((10^999)^999)^999"))
        assertNull(Calc.eval("(10^999)^999"))
        kotlin.test.assertTrue((System.nanoTime() - t0) / 1_000_000 < 200, "too slow")
        assertNull(Calc.eval("9^999^999"))
        assertEquals("1,000,000", f("10^6"))
    }

    @Test fun percentIsDivideBy100() = assertEquals("15", f("150*10%"))

    @Test fun invalidReturnsNull() {
        assertNull(Calc.eval("1/0")); assertNull(Calc.eval("2+")); assertNull(Calc.eval("abc")); assertNull(Calc.eval(""))
    }

    @Test fun koreanUnits() {
        assertEquals("35000", Calc.normalizeKoreanNumbers("3만 5천원"))
        assertEquals("150000000", Calc.normalizeKoreanNumbers("1.5억"))
        assertEquals("12000/4", Calc.normalizeKoreanNumbers("1만2천원/4"))
        assertEquals("30000 4명", Calc.normalizeKoreanNumbers("3만원 4명"))
        assertEquals("1500", Calc.normalizeKoreanNumbers("1,500원"))
        assertEquals("30000 4명", Calc.normalizeKoreanNumbers("3만 4명"))
    }
}
