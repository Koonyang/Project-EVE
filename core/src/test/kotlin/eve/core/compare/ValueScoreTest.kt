package eve.core.compare

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ValueScoreTest {
    private fun side(won: Long?, stars: Double?, reviews: Long?) = Side(
        "x", prices = listOfNotNull(won?.let { SitePrice(it, 1) }), rating = stars?.let { Rating(it, reviews, 1) },
    )

    @Test fun specExample() {
        val s = ValueScore.of(side(30_000, 4.6, 2000), side(20_000, 4.8, 10))!!
        assertEquals(93, s.a)
        assertEquals(100, s.b)
        assertTrue(s.close)
    }

    @Test fun differenceOverTenIsNotClose() =
        assertFalse(ValueScore.of(side(20_000, 4.5, 1000), side(10_000, 4.5, 1000))!!.close)

    @Test fun missingValueMeansNoScore() {
        val ok = side(10_000, 4.5, 100)
        for (bad in listOf(side(null, 4.5, 100), side(10_000, null, null), side(10_000, 4.5, null))) {
            assertNull(ValueScore.of(ok, bad))
            assertNull(ValueScore.of(bad, ok))
        }
    }

    @Test fun bothZeroMeansNoScore() = assertNull(ValueScore.of(side(10_000, 1.0, 5000), side(20_000, 1.5, 5000)))

    @Test fun oneZeroStaysZero() =
        assertEquals(ValueScores(0, 100), ValueScore.of(side(10_000, 1.0, 5000), side(20_000, 4.5, 5000)))

    @Test fun middlePriceIsUsed() {
        fun p(vararg w: Long) = ValueScore.price(Side("x", prices = w.map { SitePrice(it, 1) }))?.won
        assertEquals(20_000, p(90_000, 1_000, 20_000))
        assertEquals(1_000, p(20_000, 1_000))
        assertNull(p())
    }
}
