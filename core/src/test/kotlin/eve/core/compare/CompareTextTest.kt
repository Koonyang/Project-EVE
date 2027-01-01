package eve.core.compare

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

internal fun sampleReport(
    a: Side = Side("버즈", listOf(SitePrice(30_000, 1), SitePrice(29_000, 2), SitePrice(35_000, 2)), Rating(4.6, 2000, 1),
        pros = listOf(Fact("통화가 또렷함", 1), Fact("가벼움", 2)), cons = listOf(Fact("케이스가 큼", 2))),
    b: Side = Side("에어팟", listOf(SitePrice(20_000, 3)), Rating(4.8, 10, 3), pros = listOf(Fact("연결이 쉬움", 3))),
    product: Boolean = true, focus: List<String> = emptyList(),
) = CompareReport("r", 0, product, focus, a, b, listOf(
    Source(1, "가게 하나", "https://www.a.kr/1"), Source(2, "가게 둘", "https://b.kr/2"), Source(3, "가게 셋", "https://c.kr/3"),
), "", false)

class CompareTextTest {
    private fun row(r: CompareReport, label: String) = CompareText.rows(r).find { it.label == label }

    @Test fun rowsInOrder() {
        val r = sampleReport()
        assertEquals("버즈 vs 에어팟", CompareText.title(r))
        assertEquals(listOf("가격", "별점", "가성비", "장점", "단점"), CompareText.rows(r).map { it.label })
        assertEquals(CompareRow("가격", CompareCell("30,000원", listOf(1)), CompareCell("20,000원", listOf(3))), row(r, "가격"))
        assertEquals("4.6 (리뷰 2,000개)" to "4.8 (리뷰 10개)", row(r, "별점")!!.let { it.a.text to it.b.text })
        assertEquals("93점 · 비슷함" to "100점 · 비슷함", row(r, "가성비")!!.let { it.a.text to it.b.text })
        assertEquals(CompareCell("통화가 또렷함\n가벼움", listOf(1, 2)), row(r, "장점")!!.a)
        assertEquals(CompareCell("확인 못 함"), row(r, "단점")!!.b)
    }

    @Test fun clearDifferenceHasNoCloseMark() {
        val r = sampleReport(b = Side("에어팟", listOf(SitePrice(60_000, 3)), Rating(4.6, 2000, 3)))
        assertEquals("100점" to "50점", row(r, "가성비")!!.let { it.a.text to it.b.text })
    }

    @Test fun missingRating() {
        val r = sampleReport(b = Side("에어팟", listOf(SitePrice(20_000, 3))))
        assertEquals("확인 못 함", row(r, "별점")!!.b.text)
        assertNull(row(r, "가성비"))
    }

    @Test fun unknownReviewCount() =
        assertEquals("4.0 (리뷰 수 모름)", row(sampleReport(b = Side("에어팟", rating = Rating(4.0, null, 3))), "별점")!!.b.text)

    @Test fun serviceShowsCriteriaOnly() {
        val r = sampleReport(Side("A", criteria = mapOf("데이터" to Fact("많이 줌", 1))), Side("B"), product = false, focus = listOf("데이터", "속도"))
        assertEquals(listOf("데이터", "속도", "장점", "단점"), CompareText.rows(r).map { it.label })
        assertEquals("많이 줌" to "확인 못 함", row(r, "데이터")!!.let { it.a.text to it.b.text })
    }

    @Test fun sitePricesAreSorted() {
        val r = sampleReport()
        assertEquals(listOf(ShopPrice("b.kr", "29,000원", 2), ShopPrice("a.kr", "30,000원", 1), ShopPrice("b.kr", "35,000원", 2)), CompareText.sitePrices(r, r.a))
    }

    /** 막대: 큰 값이 1. 싼 쪽이 앞선 쪽이다. */
    @Test fun metersFaceOff() {
        val r = sampleReport(b = Side("에어팟", listOf(SitePrice(60_000, 3)), Rating(4.5, 2000, 3)))
        val (price, stars, value) = CompareText.meters(r)
        assertEquals(CompareMeter("가격", MeterCell("30,000원", null, 0.5f, listOf(1)), MeterCell("60,000원", null, 1f, listOf(3)), Ahead.A), price)
        assertEquals(MeterCell("4.6", "리뷰 2,000개", 0.92f, listOf(1)), stars.a)
        assertEquals(Ahead.A, stars.ahead)
        assertEquals("100점" to Ahead.A, value.a!!.text to value.ahead)
    }

    /** 리뷰가 적은 별점이나 비슷한 점수로는 어느 쪽이 낫다고 하지 않는다. */
    @Test fun noWinnerWhenUnsure() {
        val (_, stars, value) = CompareText.meters(sampleReport())
        assertNull(stars.ahead)
        assertNull(value.ahead)
        assertEquals("비슷함", value.note)
    }

    @Test fun missingSideHasNoWinner() {
        val m = CompareText.meters(sampleReport(b = Side("에어팟")))
        assertEquals(listOf("가격", "별점"), m.map { it.label })
        assertTrue(m.all { it.b == null && it.ahead == null })
        assertEquals(emptyList(), CompareText.meters(sampleReport(product = false)))
    }

    @Test fun tableForWriting() {
        val t = CompareText.table(sampleReport())
        assertTrue("버즈: 30,000원 [1]" in t && "에어팟: 확인 못 함" in t, t)
        assertFalse("http" in t)
    }
}
