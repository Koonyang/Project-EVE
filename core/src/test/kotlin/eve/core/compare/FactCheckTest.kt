package eve.core.compare

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class FactCheckTest {
    private fun src(text: String, title: String = "버즈 프로", n: Int = 1) = SourceText(Source(n, title, "https://a.kr/$n"), text)
    private val shop = src("판매가 29,900원\n월  9,900원 · 별점 4.6 리뷰 2,000개. 통화가 또렷해요. 재생 8시간", "버즈 프로 판매")
    private fun check(json: String, vararg s: SourceText = arrayOf(shop), criteria: List<String> = emptyList(), product: Boolean = true) =
        FactCheck.side("버즈 프로", json, s.toList(), criteria, product)!!
    private fun price(text: String, quote: String, source: Int = 1) = """{"prices":[{"text":"$text","source":$source,"quote":"$quote"}]}"""
    private fun rating(stars: String, quote: String, reviews: String? = null) =
        """{"ratings":[{"stars":"$stars",${reviews?.let { "\"reviews\":\"$it\"," }.orEmpty()}"source":1,"quote":"$quote"}]}"""

    @Test fun realPriceIsKept() = assertEquals(listOf(SitePrice(29_900, 1)), check(price("29,900원", "판매가 29,900원")).prices)
    @Test fun inventedPriceIsDropped() = assertTrue(check(price("19,900원", "판매가 19,900원")).empty)
    @Test fun priceMustBeInTheQuote() = assertTrue(check(price("19,900원", "판매가 29,900원")).empty)
    @Test fun partOfAnotherPriceIsDropped() = assertTrue(check(price("9,900원", "판매가 29,900원")).empty)
    @Test fun monthlyPriceIsDropped() = assertTrue(check(price("9,900원", "월 9,900원")).empty)
    /** 구절을 짧게 잘라 보내도 원문의 앞 글자를 본다. */
    @Test fun trimmedQuoteDoesNotHideWhatComesBefore() {
        assertTrue(check(price("9,900원", "9,900원")).empty)
        assertTrue(check(price("900원", "900원")).empty)
    }
    @Test fun monthInADateIsNotMonthly() =
        assertEquals(29_900, check(price("29,900원", "1월 29,900원"), src("특가 1월 29,900원")).prices.single().won)
    @Test fun unknownSourceIsDropped() = assertTrue(check(price("29,900원", "판매가 29,900원", source = 7)).empty)
    @Test fun koreanPriceIsRead() =
        assertEquals(29_000, check(price("2만9천원", "지금 2만9천원"), src("지금 2만9천원")).prices.single().won)
    @Test fun foreignPriceIsDropped() = assertTrue(check(price("${'$'}199", "sale ${'$'}199"), src("sale ${'$'}199")).empty)
    @Test fun priceNeedsWon() = assertTrue(check(price("29,900", "판매가 29,900원")).empty)
    @Test fun samePriceIsOnce() {
        val one = """{"text":"29,900원","source":1,"quote":"판매가 29,900원"}"""
        assertEquals(1, check("""{"prices":[$one,$one]}""").prices.size)
    }

    @Test fun otherProductIsDropped() =
        assertTrue(check(price("29,900원", "판매가 29,900원"), src("판매가 29,900원", "버즈 라이브 케이스")).empty)
    @Test fun nameIsMatchedWithoutSpaces() =
        assertEquals(1, check(price("29,900원", "판매가 29,900원"), src("판매가 29,900원", "갤럭시버즈프로")).prices.size)

    @Test fun ratingWithReviews() = assertEquals(Rating(4.6, 2000, 1), check(rating("4.6", "별점 4.6 리뷰 2,000개", "2,000")).rating)
    @Test fun inventedReviewsAreDropped() = assertEquals(Rating(4.6, null, 1), check(rating("4.6", "별점 4.6 리뷰 2,000개", "9,000")).rating)
    @Test fun tenPointRatingIsDropped() {
        assertNull(check(rating("4.6", "평점 4.6/10"), src("평점 4.6/10")).rating)
        assertNull(check(rating("4.6", "평점 4.6"), src("평점 4.6 / 10")).rating)
        assertNull(check(rating("9.2", "평점 9.2"), src("평점 9.2")).rating)
        assertNull(check(rating("4.6", "10점 만점에 4.6"), src("10점 만점에 4.6")).rating)
    }
    @Test fun fivePointRatingIsKept() = assertEquals(4.6, check(rating("4.6", "평점 4.6/5"), src("평점 4.6/5")).rating?.stars)
    @Test fun mostReviewedRatingWins() {
        val r = """{"ratings":[{"stars":"5.0","reviews":"3","source":1,"quote":"별점 5.0 리뷰 3개"},{"stars":"4.5","reviews":"1,200","source":2,"quote":"별점 4.5 리뷰 1,200개"}]}"""
        assertEquals(Rating(4.5, 1200, 2), check(r, src("별점 5.0 리뷰 3개"), src("별점 4.5 리뷰 1,200개", n = 2)).rating)
    }

    @Test fun numberMissingFromQuoteDropsTheLine() =
        assertTrue(check("""{"pros":[{"text":"통화 30시간","source":1,"quote":"통화가 또렷해요"}]}""").pros.isEmpty())
    @Test fun prosAndConsAreKept() {
        val s = check("""{"pros":[{"text":"8시간 재생","source":1,"quote":"재생 8시간"}],"cons":[{"text":"통화","source":1,"quote":"통화가 또렷해요"}]}""")
        assertEquals(listOf(Fact("8시간 재생", 1)), s.pros)
        assertEquals(1, s.cons.size)
    }
    @Test fun atMostFivePros() {
        val all = (1..7).joinToString(",") { """{"text":"장점${'가' + it}","source":1,"quote":"통화가 또렷해요"}""" }
        assertEquals(5, check("""{"pros":[$all]}""").pros.size)
    }

    @Test fun onlyAskedCriteria() {
        fun c(label: String) = """{"label":"$label","text":"또렷함","source":1,"quote":"통화가 또렷해요"}"""
        assertEquals(mapOf("통화" to Fact("또렷함", 1)), check("""{"criteria":[${c("통화")},${c("색깔")}]}""", criteria = listOf("통화")).criteria)
    }
    @Test fun serviceHasNoPrice() = assertTrue(check(price("29,900원", "판매가 29,900원"), product = false).empty)

    @Test fun brokenJsonIsNull() {
        assertNull(FactCheck.side("버즈 프로", "모르겠어요", listOf(shop), emptyList(), true))
        assertNull(FactCheck.side("버즈 프로", null, listOf(shop), emptyList(), true))
        assertNull(FactCheck.side("버즈 프로", "} {", listOf(shop), emptyList(), true))
    }
    @Test fun jsonInsideTextIsRead() =
        assertEquals(1, check("정리했어요\n```json\n${price("29,900원", "판매가 29,900원")}\n```").prices.size)
    @Test fun oneBadItemDoesNotSpoilTheRest() =
        assertEquals(1, check("""{"prices":["x",{"text":null},{"text":"29,900원","source":"1","quote":"판매가 29,900원"}],"pros":"없음"}""").prices.size)

    @Test fun numbersMustBeWhole() {
        assertTrue(numbersKnown("29900원이고 4.6점", "29,900원 4.6"))
        assertFalse(numbersKnown("9,900원", "29,900원"))
        assertTrue(numbersKnown("숫자 없음", ""))
    }

    private fun prices(name: String, text: String, quote: String, s: SourceText) = FactCheck.side(name, price(text, quote), listOf(s), emptyList(), true)!!.prices.map { it.won }
    private fun sold(name: String, title: String, text: String = "판매가 129,000원") = prices(name, "129,000원", "129,000원", src(text, title)).isNotEmpty()

    @Test fun accessoriesAndUsedAreDropped() {
        for (t in listOf("갤럭시 버즈 프로 케이스", "버즈 프로 이어팁", "버즈 프로 중고")) assertFalse(sold("버즈 프로", t), t)
        assertFalse(sold("버즈 프로", "버즈 프로", "전용 케이스 129,000원"))
        assertTrue(sold("버즈 프로", "버즈 프로", "케이스 9,000원 본품 129,000원"))
        assertTrue(sold("에어팟 프로 2", "에어팟 프로 2세대 MagSafe 충전 케이스"), "본품 이름에 든 말")
        assertTrue(sold("버즈 프로 케이스", "버즈 프로 케이스"), "케이스를 비교할 때")
    }
    @Test fun otherModelsAreDropped() {
        assertFalse(sold("갤럭시 S25", "갤럭시 S25 울트라"))
        assertFalse(sold("갤럭시 S25", "갤럭시 S25+ 256GB"))
        assertFalse(sold("갤럭시 버즈3", "갤럭시 버즈3 프로"))
        assertFalse(sold("에어팟 프로 2", "에어팟 프로 1세대"))
        assertFalse(sold("아이폰 16", "아이폰 15", "판매가 129,000원, 16GB 메모리 160,000원"))
        assertFalse(sold("에어팟 프로 2", "갤럭시 버즈 프로 2"))
        assertTrue(sold("갤럭시 S25", "갤럭시 S25, S25 울트라 가격"))
    }
    @Test fun sameModelWrittenDifferently() {
        assertTrue(sold("소니 WH-1000XM5", "SONY WH-1000XM5"))
        assertTrue(sold("소니 WH-1000XM5", "소니 WH1000XM5"))
        assertTrue(sold("갤럭시 버즈3 프로", "버즈3 프로 블랙"))
        assertTrue(sold("갤럭시 버즈3 프로", "삼성 갤럭시 버즈 3 프로"))
        assertTrue(sold("에어팟 프로 2세대", "에어팟 프로 2"))
        assertTrue(sold("갤럭시 S25", "갤럭시S25 129,000원"))
    }

    @Test fun moneyThatIsNotThePriceIsDropped() {
        for (t in listOf("월 렌탈료 129,000원", "월 최대 129,000원", "월납 129,000원", "12개월 할부 129,000원", "129,000원/월", "129,000원 x 12개월",
            "129,000원씩", "배송비 129,000원", "할인 -129,000원", "129,000원 할인", "129,000원 적립")) assertFalse(sold("버즈 프로", "버즈 프로", t), t)
        for (t in listOf("할인가 129,000원", "129,000원 12개월 무이자", "129,000원 배송비 무료", "1월 129,000원", "쿠폰할인가 129,000원"))
            assertTrue(sold("버즈 프로", "버즈 프로", t), t)
    }
    @Test fun partOfAKoreanAmountIsDropped() {
        assertEquals(emptyList(), prices("버즈 프로", "9천원", "9천원", src("지금 2만9천원")))
        assertEquals(emptyList(), prices("버즈 프로", "9,900원", "9,900원", src("지금 1만 9,900원")))
    }

    @Test fun titleCanBeQuoted() = assertEquals(listOf(129_000L), prices("버즈 프로", "129,000원", "버즈 프로 129,000원", src("무료배송", "버즈 프로 129,000원")))
    @Test fun spacingInPricesIsIgnored() {
        assertEquals(listOf(29_900L), prices("버즈 프로", "29,900원", "29,900 원", src("판매가 29,900 원")))
        assertEquals(listOf(29_900L), prices("버즈 프로", "KRW 29,900", "KRW 29,900", src("KRW 29,900")))
    }
    @Test fun ratingWrittenWithPoint() {
        assertEquals(4.6, check(rating("4.6점", "별점 4.6점"), src("별점 4.6점")).rating?.stars)
        assertEquals(4.6, check(rating("4.6/5", "별점 4.6/5"), src("별점 4.6/5")).rating?.stars)
        for (t in listOf("평점 4.6점/10점", "평점 4.6점 / 10", "평점 4.6점 (만점 10점)")) assertNull(check(rating("4.6", t), src(t)).rating, t)
    }
}
