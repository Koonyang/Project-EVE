package eve.core.life

import eve.core.Action
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

// 값은 모두 지어낸 것이다. 저장소가 공개라 실제 문자는 넣지 않는다.
private val AT = LocalDateTime.parse("2026-12-20T18:31")
private fun nh(won: String = "12,300", at: String = "12/20 18:30", shop: String = "시외버스 모바일 전자승차권", pay: String = "일시불", head: String = "승인") =
    "[Web발신]\nNH카드1*2*$head\n홍*동\n${won}원 ($pay)\n$at\n$shop"
private fun kt(won: String = "9,900", head: String = "콘텐츠이용료(Google) [정기결제]") = """[Web발신]
  
$head 
 
* 금액 : $won 원 
* 상품명 : Some Pro Subscription (Some by Maker) 
* 주문번호 : g000000000000000000000000 
* 구매일시 : 2026/12/18 00:22 

▶'미리납부’ 방법과 ‘이벤트’ 확인하기 
https://example.com

▶ Google Play 결제취소 문의:
또는 080-000-0000

본인이 아닐 경우 114 혹은 아래 바로가기를 통해 즉시 차단 하시기 바랍니다."""

private fun paid(body: String, at: LocalDateTime = AT) = (PayNotice.read(body, at) as? PayRead.Paid)?.payment ?: error("못 읽음: $body")

class PayNoticeTest {
    @Test fun readsTheTwoKnownShapes() {
        assertEquals(Payment("NH카드", PayKind.CARD, "시외버스 모바일 전자승차권", 12_300, "2026-12-20", "18:30", sure = true), paid(nh()))
        assertEquals(paid(nh()), paid(nh().replace("\n", " "))) // 알림이 줄바꿈을 없애도
        assertEquals(paid(nh()), paid(nh() + "\n누적 1,234,000원"))
        assertEquals(Payment("휴대폰 결제", PayKind.PHONE, "Some Pro Subscription", 9_900, "2026-12-18", "00:22", sure = true), paid(kt()))
        assertEquals("Some Pro Subscription", paid(kt().replace(Regex(" *\n+ *"), " ")).shop)
    }

    @Test fun yearIsTheNearestPast() {
        assertEquals("2026-12-31", paid(nh(at = "12/31 23:59"), LocalDateTime.parse("2027-01-01T00:01")).date)
        assertEquals("2026-12-31", paid(nh(at = "01/01 00:01"), LocalDateTime.parse("2026-12-31T23:59")).date) // 시계가 조금 다름
        assertEquals("2025-12-25", paid(nh(at = "12/25 10:00")).date)
        assertEquals("2024-02-29", paid(nh(at = "02/29 10:00")).date)
        assertNull(PayNotice.read(nh(at = "13/40 10:00"), AT))
    }

    @Test fun ignoresWhatIsNotSpent() {
        listOf(
            "(광고) 봄맞이 카드 할인 최대 10,000원 12/20 10:00 승인 고객 대상", "[NH카드] 인증번호 123456 결제금액 12,300원",
            "NH카드 12월 청구금액 345,000원 결제일 12/25", "농협 입금 50,000원 12/20 10:00 홍길동 잔액 100,000원",
            "신용대출 승인 완료! 3,000만원 카드 12/20 10:00", "내일 12/21 10:00에 카드 찾으러 와", "어제 밥값 12,300원 보내줘", "",
        ).forEach { assertNull(PayNotice.read(it, AT), it) }
        listOf(nh(head = "승인거절"), nh() + "\n한도초과 승인불가", "하나카드 승인거절 12,300원 잔액부족").forEach {
            assertTrue(PayNotice.read(it, AT) !is PayRead.Paid, it)
        }
    }

    @Test fun unsureShapesAreMarked() {
        val other = paid("[Web발신]\n[KB국민카드]1234 승인\n홍*동님\n45,000원 일시불\n12/20 12:10\n어떤식당\n누적 900,000원")
        assertEquals("어떤식당" to 45_000L, other.shop to other.won)
        assertTrue(!other.sure && !other.canceled)
        assertEquals(3, paid(nh(pay = "3개월")).months)
        assertTrue(paid(nh(head = "승인취소")).let { it.canceled && !it.sure })
        val usd = paid("신한카드 해외승인 홍*동 USD 12.00 12/20 03:10 SOME SHOP")
        assertEquals("USD 12.00" to 0L, usd.foreign to usd.won)
        val cut = kt().substringBefore("* 상품명")
        assertTrue(paid(cut).let { it.shop.isEmpty() && !it.sure && it.won == 9_900L })
        assertTrue(!paid(nh(shop = "스타벅…")).sure)
        assertTrue(paid(kt(head = "콘텐츠이용료 결제취소")).canceled && !paid(kt()).canceled)
    }
}

class PayDeskTest {
    private var book = LifeBook()
    private var n = 0
    private fun got(body: String, trusted: Boolean = true) =
        PayDesk.receive(book, paid(body), "15880000", trusted, (++n).toLong(), "p$n")?.also { book = it.book }
    private fun answer(yes: Boolean) = assertNotNull(PayDesk.answer(book, book.asks.last().id, yes, 99)).also { book = it.book }
    private fun question() = PayDesk.question(book, book.asks.last())
    private fun say(name: String, value: String, date: String = "2026-12-20", separate: Boolean = false) =
        LifeDesk.run(book, Action.LogEntry(LifeKind.SPEND, name, value, SpendCategory.FOOD, date, separate = separate), LocalDate.parse("2026-12-20"), (++n).toLong()) { "s$n" }
            .also { o -> o.book?.let { book = it } }.reply

    @Test fun logsSureOnesOnce() {
        val e = got(nh())!!.logged!!
        assertEquals("12/20 시외버스 모바일 전자승차권 12,300원(교통)", LifeText.line(e))
        assertEquals("교통으로 적었어요.", LifeText.pay(e))
        assertNull(got(nh()))
        book = LifeLog.remove(book, e.id)
        assertNull(got(nh())) // 지워도 되살아나지 않는다
        assertNotNull(got(nh(at = "12/20 18:29")))
        assertEquals(1, book.entries.size)
    }

    @Test fun newSenderAsksOnceThenStillChecksDuplicates() {
        say("점심", "9천 원")
        got(nh(won = "9,000", shop = "김밥나라"), trusted = false)
        assertTrue("15880000에서 온 첫 결제 문자" in question().text)
        val a = answer(true)
        assertEquals("15880000" to PayAsk.SAME, a.trust to a.next?.why)
        assertEquals("아까 적은 12/20 점심 9,000원(식비) 기록과 같은 거예요?", question().text)
        assertNull(answer(true).trust)
        assertEquals(listOf("점심" to "김밥나라"), book.entries.map { it.name to it.shop })
        assertTrue(book.asks.isEmpty())
        assertNull(PayDesk.answer(book, "p2", true, 0))
    }

    @Test fun decliningLeavesNothing() {
        got(nh(), trusted = false)
        assertNull(answer(false).trust)
        assertTrue(book.entries.isEmpty() && book.asks.isEmpty())
    }

    @Test fun separatePurchasesOfTheSamePrice() {
        say("점심", "9천 원"); got(nh(won = "9,000", shop = "김밥나라")); answer(false)
        assertEquals(2, book.entries.size)
    }

    @Test fun speakingAfterTheNoticeDoesNotDouble() {
        got(nh(won = "9,000", shop = "김밥나라"))
        assertEquals("9,000원은 결제 문자로 이미 적혀 있어요(김밥나라). 따로 적을까요?", say("점심", "9천 원"))
        assertEquals(1, book.entries.size)
        say("점심", "9천 원", date = "2026-12-19"); say("점심", "9천 원", separate = true)
        assertEquals(3, book.entries.size)
    }

    @Test fun cancelRemovesRefundsOrDropsThePendingOne() {
        got(nh())
        got(nh(head = "승인취소", at = "12/20 18:31"))
        assertEquals("12/20 시외버스 모바일 전자승차권 12,300원(교통) 기록을 지울까요?", question().text)
        answer(true)
        assertTrue(book.entries.isEmpty())
        got(nh(won = "5,000", head = "승인취소")); answer(true)
        assertEquals(-5000.0, book.entries.single().value)
        val pending = got(nh(won = "7,000", pay = "3개월"))!!.ask!!
        assertEquals(pending.id, got(nh(won = "7,000", head = "승인취소"))!!.dropped)
        assertTrue(book.asks.isEmpty())
    }

    @Test fun installmentAndForeignAsk() {
        got(nh(pay = "3개월"))
        assertEquals("3개월 할부예요. 전체 금액으로 적을까요?", question().text)
        assertEquals("교통으로 적었어요.", answer(true).reply)
        got("신한카드 해외승인 홍*동 USD 12.00 12/20 03:10 SOME SHOP")
        assertNull(question().yes)
        answer(true)
        assertEquals(1, book.entries.size)
    }

    @Test fun phoneBillDoesNotCountTwice() {
        got(kt())
        fun bill(won: String, at: String) = PayDesk.receive(book, paid(nh(won = won, at = at, shop = "KT통신요금 자동납부"), LocalDateTime.parse("2027-01-25T10:00")), "s", true, 5, "bill$won")!!.also { book = it.book }
        assertEquals(PayAsk.BILL, bill("60,000", "01/25 09:00").ask?.why)
        assertTrue("9,900원이 들어 있을 수 있어요" in question().text)
        answer(true)
        assertEquals(50_100.0 to SpendCategory.LIVING, book.entries.last().let { it.value to it.category })
        assertNotNull(bill("5,000", "01/25 09:10").logged) // 휴대폰 결제보다 적으면 다른 요금
        assertNotNull(got(nh(shop = "KTX 서울역"))!!.logged)
    }

    @Test fun learnsCategoryWhereverItIsFixed() {
        val e = got(nh(shop = "한빛상회"))!!.logged!!
        assertEquals(SpendCategory.OTHER, e.category)
        LifeDesk.run(book, Action.EditLog("한빛상회", category = SpendCategory.FOOD, name = "반찬"), LocalDate.parse("2026-12-20"), 1) { "" }.book?.let { book = it }
        assertEquals(SpendCategory.FOOD, got(nh(shop = "한빛 상회", at = "12/20 10:00"))!!.logged!!.category)
        assertEquals(1, LifeLog.find(book, "반찬").size)
        assertEquals(book, LifeBook.decode(book.encode()))
    }

    @Test fun shopWords() {
        mapOf("스타벅스 강남점" to SpendCategory.FOOD, "CU 역삼점" to SpendCategory.FOOD, "쿠팡이츠" to SpendCategory.FOOD, "쿠팡" to SpendCategory.SHOPPING,
            "스마트로" to SpendCategory.OTHER, "KTX" to SpendCategory.TRANSPORT, "KT&G" to SpendCategory.OTHER, "온누리약국" to SpendCategory.MEDICAL,
            "FOCUS" to SpendCategory.OTHER).forEach { (s, c) -> assertEquals(c, ShopCategory.of(s, emptyMap()), s) }
    }

    @Test fun oldBookOpens() = assertEquals(LifeBook(), LifeBook.decode("""{"entries":[]}"""))
}
