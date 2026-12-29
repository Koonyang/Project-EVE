package eve.core.perk

import eve.core.Action
import eve.core.ToolParser
import eve.core.life.PayKind
import eve.core.life.Payment
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

private val TODAY = LocalDate.parse("2026-12-28")
private fun perk(name: String, benefit: String, vararg places: String, kind: PerkKind = PerkKind.COUPON, until: String? = null, told: Int = 0, app: String? = null) =
    Perk(name, kind, name, benefit, places.toList(), until, app = app, told = told)

class BenefitTest {
    @Test fun numbersAreReadFromWords() {
        for ((text, want) in listOf(
            "10% 할인" to Benefit(rate = 10.0),
            "10% 할인 최대 5천 원" to Benefit(rate = 10.0, max = 5000),
            "천 원당 100원 할인" to Benefit(rate = 10.0),
            "1,000원당 50원 적립" to Benefit(rate = 5.0),
            "2만 원 이상 3천 원 할인" to Benefit(won = 3000, min = 20_000),
            "쿠폰이 3천 원" to Benefit(won = 3000),
            "15,000원 이상 결제하면 2.5퍼센트, 월 1만 원 한도" to Benefit(rate = 2.5, min = 15_000, max = 10_000),
            "전월 30만 원 이상 쓰면 5% 할인" to Benefit(rate = 5.0),
            "전월 실적 30만 원 이상, 1만 원 이상 7% 할인" to Benefit(rate = 7.0, min = 10_000),
            "버거 세트 5,900원에" to Benefit(),
            "아메리카노 1+1" to Benefit(),
        )) assertEquals(want, Benefit.parse(text), text)
    }

    @Test fun savingIsCappedAndNeedsTheMinimum() {
        val b = Benefit(rate = 10.0, min = 10_000, max = 3000)
        assertNull(b.saving(9_999))
        assertEquals(1000, b.saving(10_000))
        assertEquals(3000, b.saving(100_000))
        assertEquals(2000, Benefit(won = 5000).saving(2000))
    }
}

class PerkPlacesTest {
    private fun ok(place: String, where: String, broad: Boolean = false) = PerkPlaces.matches(perk("a", "5%", place), where, broad)

    @Test fun brandsAndGroups() {
        assertTrue(ok("편의점", "지에스25 역삼점"))
        assertTrue(ok("GS25", "GS25"))
        assertFalse(ok("GS25", "씨유 강남점"))
        assertTrue(ok("GS25", "편의점", broad = true))
        assertFalse(ok("GS25", "편의점"))
        assertTrue(ok("배민", "배달의민족"))
        assertTrue(ok("한빛상회", "한빛 상회 본점"))
        assertFalse(ok("한빛상회", "다른가게"))
        assertTrue(PerkPlaces.matches(perk("a", "1%"), "아무 데나", false))
        assertTrue(PerkPlaces.matches(perk("a", "1%", app = "쿠팡"), "쿠팡", false))
        assertFalse(PerkPlaces.matches(perk("a", "1%", app = "쿠팡"), "요기요", false))
    }

    @Test fun lookAlikesAreNotMixed() {
        assertFalse(ok("쿠팡", "쿠팡이츠"))
        assertFalse(ok("쿠팡이츠", "쿠팡"))
        assertFalse(ok("이마트", "이마트24 신촌점"))
        assertFalse(ok("마트", "이마트24"))
        assertFalse(ok("CU", "CUP STORE"))
        assertFalse(ok("쇼핑", "쿠팡이츠"))
    }
}

class PerkDeskTest {
    private var book = PerkBook()
    private var n = 0
    private fun run(a: Action.Perks) = PerkDesk.run(book, a, TODAY, (++n).toLong()) { "p$n" }.also { o -> o.book?.let { book = it } }.reply
    private fun coupon(name: String, benefit: String, vararg places: String, until: String? = null) =
        run(Action.SavePerk(PerkKind.COUPON, name, benefit, places.toList(), until))

    @Test fun savesFixesAndRemoves() {
        assertEquals("저장했음: 배민 쿠폰: 3천 원 할인 (배달의민족, 내일까지)", coupon("배민 쿠폰", "3천 원 할인", "배달의민족", until = "2026-12-29"))
        assertTrue(coupon("배민 쿠폰", "3천 원 할인", "배달의민족", until = "2026-12-29").startsWith("이미 저장돼 있음"))
        assertTrue(run(Action.SavePerk(null, null, null, until = "2027-01-05", target = "배민")).endsWith("(배달의민족, 2027년 1월 5일까지)"))
        assertEquals(1, book.perks.size)
        coupon("배민 첫주문 쿠폰", "5천 원 할인", "배달의민족")
        assertTrue(run(Action.RemovePerk("배민")).startsWith("오류: 여러 개라 못 고름"))
        assertTrue(run(Action.RemovePerk("첫주문")).startsWith("지웠음"))
        assertTrue(run(Action.RemovePerk("없는것")).startsWith("오류"))
        assertEquals(listOf("배민 쿠폰"), book.perks.map { it.name })
    }

    @Test fun badInputIsRefused() {
        assertFailsWith<IllegalArgumentException> { coupon("쿠폰", "3천 원", until = "2026-12-27") }
        assertFailsWith<IllegalArgumentException> { coupon("쿠폰", " ") }
        val web = Action.SavePerk(PerkKind.CARD, "신한카드", "5% 할인", listOf("편의점"), fromWeb = true)
        assertTrue("confirmed" in assertFailsWith<IllegalArgumentException> { run(web) }.message!!)
        assertTrue(book.perks.isEmpty())
        run(web.copy(confirmed = true))
        assertEquals(1, book.perks.size)
    }

    @Test fun bestFirstAndUnknownsAreSaid() {
        run(Action.SavePerk(PerkKind.CARD, "신한카드", "5% 할인", listOf("편의점"), note = "전월 실적 30만 원"))
        run(Action.SavePerk(PerkKind.MEMBERSHIP, "KT 멤버십", "천 원당 100원 할인", listOf("GS25"), app = "KT 멤버십"))
        coupon("2만 쿠폰", "2만 원 이상 5천 원 할인", "편의점")
        coupon("배민 쿠폰", "3천 원 할인", "배민")
        val small = run(Action.FindPerk("편의점", 10_000)).lines()
        assertTrue("KT 멤버십" in small[1] && "약 1,000원" in small[1] && "여는 앱: KT 멤버십" in small[1])
        assertTrue("전월 실적 30만 원 확인 필요" in small[2])
        assertTrue(small[3].startsWith("금액이 모자라 못 씀: 2만 쿠폰"))
        assertEquals(4, small.size)
        assertTrue("2만 쿠폰" in run(Action.FindPerk("편의점", 30_000)).lines()[1])
        assertTrue(run(Action.FindPerk("영화관")).startsWith("저장한 혜택 중"))
        assertEquals(5, run(Action.FindPerk(null)).lines().size)
    }

    @Test fun expiredIsNotOfferedAndIsCleanedUp() {
        book = PerkBook(listOf(perk("어제", "5%", until = "2026-12-27"), perk("옛날", "5%", until = "2026-11-01")))
        assertTrue(run(Action.FindPerk(null)).startsWith("저장한 혜택이 없음"))
        coupon("새것", "5%")
        assertEquals(listOf("어제", "새것"), book.perks.map { it.name })
        assertEquals(book, PerkBook.decode(book.encode()))
        assertNull(PerkBook.decode("{\"perks\":[{\"id\":1}]}"))
    }

    private fun pay(shop: String, issuer: String = "NH카드", canceled: Boolean = false) = Payment(issuer, PayKind.CARD, shop, 10_000, TODAY.toString(), "10:00", canceled)

    @Test fun missedPerkIsToldOnceAWeek() {
        val day = 24L * 3600 * 1000
        book = PerkBook(listOf(
            perk("KT", "10%", "GS25", kind = PerkKind.MEMBERSHIP), perk("신한카드", "5%", "편의점", kind = PerkKind.CARD),
            perk("농협카드", "3%", "편의점", kind = PerkKind.CARD), perk("삼성카드", "1%", "편의점", kind = PerkKind.CARD), perk("어디서나", "1%"),
        ))
        val now = 100 * day
        val (after, found) = assertNotNull(PerkDesk.missed(book, pay("GS25 역삼점"), now))
        assertEquals(listOf("KT", "신한카드"), found.map { it.name })
        assertNull(PerkDesk.missed(after, pay("GS25 역삼점"), now + day))
        assertNotNull(PerkDesk.missed(after, pay("GS25 역삼점"), now + 7 * day))
        assertNull(PerkDesk.missed(book, pay("GS25", canceled = true), now))
        assertNull(PerkDesk.missed(book, pay("한빛상회"), now))
        assertEquals(listOf("KT"), PerkDesk.missed(book, pay("GS25", issuer = "신한카드"), now)!!.second.map { it.name })
    }

    @Test fun toolArguments() {
        assertEquals(Action.SavePerk(PerkKind.COUPON, "쿠폰", "3천 원 할인", listOf("GS25", "CU"), "2027-01-05"),
            ToolParser.parse("save_perk", """{"kind":"coupon","name":"쿠폰","benefit":"3천 원 할인","places":"GS25, CU","until":"2027-01-05"}""").getOrThrow())
        assertTrue(ToolParser.parse("save_perk", """{"kind":"coupon","name":"쿠폰"}""").isFailure)
        assertTrue(ToolParser.parse("save_perk", """{"target":"쿠폰","until":"2027-01-05"}""").isSuccess)
        assertEquals(Action.FindPerk("편의점", 20_000), ToolParser.parse("find_perk", """{"where":"편의점","amount":"2만 원"}""").getOrThrow())
    }
}

class PerkAlertsTest {
    private fun at(s: String) = LocalDateTime.parse(s)

    @Test fun threeDaysBeforeAndOnTheDay() {
        var b = PerkBook(listOf(perk("a", "5%", until = "2027-01-05"), perk("b", "5%")))
        assertEquals(at("2027-01-02T10:00"), PerkAlerts.wakeAt(b, at("2026-12-28T12:00")))
        assertTrue(PerkAlerts.due(b, at("2027-01-02T09:59")).isEmpty())
        assertEquals(1, PerkAlerts.due(b, at("2027-01-03T20:00")).size) // 꺼져 있다 늦게 켜짐
        b = PerkAlerts.mark(b, at("2027-01-03T20:00"))
        assertTrue(PerkAlerts.due(b, at("2027-01-03T20:01")).isEmpty())
        assertEquals(at("2027-01-05T10:00"), PerkAlerts.wakeAt(b, at("2027-01-03T20:01")))
        b = PerkAlerts.mark(b, at("2027-01-05T10:01"))
        assertNull(PerkAlerts.wakeAt(b, at("2027-01-05T10:02")))
    }

    /** 앞의 알림을 못 한 채 당일 새벽이 돼도, 지금 깨우라고 되풀이하지 않는다. */
    @Test fun earlyOnTheLastDayWaitsForTen() {
        val b = PerkBook(listOf(perk("a", "5%", until = "2027-01-05")))
        assertTrue(PerkAlerts.due(b, at("2027-01-05T07:00")).isEmpty())
        assertEquals(at("2027-01-05T10:00"), PerkAlerts.wakeAt(b, at("2027-01-05T07:00")))
        assertNull(PerkAlerts.wakeAt(b, at("2027-01-06T07:00")))
    }

    @Test fun justSavedIsNotRepeated() {
        assertEquals(listOf(0, 1, 2), listOf("2027-01-05", "2026-12-31", "2026-12-28").map { PerkDesk.clean(perk("a", "5%", until = it), TODAY).told })
    }
}

class CheckoutTest {
    @Test fun orderScreensAreFound() {
        assertEquals(Order(12_300), Checkout.read(listOf("장바구니", "결제수단", "배달팁", "3,000원", "12,300원 결제하기")))
        assertEquals(Order(23_000), Checkout.read(listOf("할인쿠폰", "총 결제금액", "23,000원", "결제하기")))
        assertEquals(Order(null), Checkout.read(listOf("결제 수단", "주문하기")))
    }

    @Test fun otherScreensAreNot() {
        assertNull(Checkout.read(listOf("상품 상세", "9,900원", "바로 주문하기")))
        assertNull(Checkout.read(listOf("주문 내역", "결제 금액", "12,300원", "재주문하기")))
        assertNull(Checkout.read(listOf("주문이 완료되었습니다", "결제 금액", "12,300원", "다른 상품 주문하기")))
        assertNull(Checkout.read(listOf("결제수단 관리", "카드 추가")))
    }

    @Test fun bubbleShowsOnlyWhatWorks() {
        val book = PerkBook(listOf(
            perk("쿠폰", "3천 원 할인", "배민", until = "2026-12-29"), perk("큰 쿠폰", "3만 원 이상 5천 원 할인", "배민"),
            perk("카드", "5% 할인", "배달", kind = PerkKind.CARD), perk("다른 곳", "50%", "요기요"),
        ))
        assertEquals("여기서 쓸 수 있어요\n· 쿠폰: 3천 원 할인 (배민, 내일까지)\n· 카드: 5% 할인 (배달, 실적·한도 확인 필요)",
            Checkout.bubble(book, "배달의민족", Order(20_000), TODAY))
        assertNull(Checkout.bubble(book, "한빛샵", Order(20_000), TODAY))
    }

    /** "배민 쿠폰 썼어"에 AI가 '마지막'을 지우라고 해도 예전에 저장한 다른 혜택을 지우지 않는다. */
    @Test fun lastMeansJustSaved() {
        val day = java.time.LocalDate.parse("2026-12-28")
        val b = PerkBook(listOf(perk("배민 쿠폰", "3천 원"), perk("KT 멤버십", "10% 할인").copy(at = 1_000)))
        fun remove(t: String, now: Long) = PerkDesk.run(b, Action.RemovePerk(t), day, now) { "x" }
        assertEquals(listOf("배민 쿠폰"), remove("마지막", 60_000).book!!.perks.map { it.name })
        assertNull(remove("마지막", 3_600_000).book)
        assertEquals(listOf("KT 멤버십"), remove("배민", 3_600_000).book!!.perks.map { it.name })
    }

    @Test fun januaryCouponInDecemberIsNextYear() {
        val day = java.time.LocalDate.parse("2026-12-28")
        fun save(until: String) = PerkDesk.run(PerkBook(), Action.SavePerk(PerkKind.COUPON, "쿠폰", "3천 원", until = until), day, 1) { "x" }.book!!.perks.single().until
        assertEquals("2027-01-05", save("2026-01-05"))
        assertEquals("2027-01-05", save("2027-01-05"))
        assertFailsWith<IllegalArgumentException> { save("2026-12-27") } // 어제 끝난 건 그대로 끝난 것
        assertFailsWith<IllegalArgumentException> { save("2026-08-01") }
    }

    /** AI가 모르는 혜택을 "우주패스 혜택"이라고 채워 저장하던 것. 맞다고 했다고(confirmed) 우겨도 안 받는다. */
    @Test fun emptyBenefitIsNotSaved() {
        val a = Action.SavePerk(PerkKind.MEMBERSHIP, "우주패스 멤버십", "우주패스 혜택", fromWeb = true, confirmed = true)
        val day = java.time.LocalDate.parse("2026-12-28")
        assertTrue("web_search" in assertFailsWith<IllegalArgumentException> { PerkDesk.run(PerkBook(), a, day, 1) { "x" } }.message!!)
        // 쿠폰은 이름에 혜택이 들어 있을 때가 많다.
        for ((name, b) in listOf("올리브영 5천 원 할인 쿠폰" to "5천 원 할인", "무료배송 쿠폰" to "무료배송")) {
            assertNotNull(PerkDesk.run(PerkBook(), Action.SavePerk(PerkKind.COUPON, name, b), day, 1) { "x" }.book, name)
        }
        for (b in listOf("멤버십 혜택 제공", "다양한 할인", "할인")) assertTrue(PerkDesk.empty(b, "우주패스 멤버십"), b)
        for (b in listOf("10% 할인", "무료 배송", "생일 쿠폰", "천 원당 100원 적립", "아메리카노 1잔", "1+1")) assertTrue(!PerkDesk.empty(b, "우주패스 멤버십"), b)
    }
}
