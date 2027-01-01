package eve.core.perk

import eve.core.Action
import eve.core.routine.Routine
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

private val DAY = LocalDate.parse("2026-12-28")

/** 흰(또는 [paper]) 화면에 바코드들을 그린다. */
private fun screen(w: Int, h: Int, vararg at: Triple<Barcode, Int, Int>, paper: Int = -1, ink: Int = 0xFF000000.toInt()): IntArray {
    val px = IntArray(w * h) { paper }
    for ((b, left, top) in at) {
        val g = assertNotNull(Barcodes.grid(b))
        val k = 3
        for (y in 0 until if (b.flat) 120 else g.height * k) for (x in 0 until g.width * k) {
            if (g.dark[(if (b.flat) 0 else y / k) * g.width + x / k]) px[(top + y) * w + left + x] = ink
        }
    }
    return px
}

class BarcodeReadTest {
    private val card = Barcode("CODE_128", "1234567890123456")

    @Test fun everyKindSurvivesARoundTrip() {
        for (b in listOf(
            card, Barcode("CODE_128", "KT-ab12"), Barcode("CODE_128", "\u00f10112345678901231"), Barcode("CODE_39", "ABC123"), Barcode("ITF", "12345678"),
            Barcode("EAN_13", "8801234567893"), Barcode("QR_CODE", "멤버십 12345"), Barcode("PDF_417", "PASS-1234"),
        )) assertEquals(b, Barcodes.read(screen(900, 700, Triple(b, 90, 90)), 900, 700), b.format)
    }

    @Test fun checkoutBarcodeWinsOverALinkQr() {
        val link = Barcode("QR_CODE", "https://example.com/event")
        assertEquals(card, Barcodes.read(screen(1080, 1400, Triple(link, 200, 100), Triple(card, 200, 800)), 1080, 1400))
        assertEquals(link, Barcodes.read(screen(1080, 1400, Triple(link, 200, 100)), 1080, 1400))
    }

    @Test fun darkModeBarcodeIsRead() =
        assertEquals(card, Barcodes.read(screen(900, 400, Triple(card, 90, 90), paper = 0xFF000000.toInt(), ink = -1), 900, 400))

    @Test fun nothingToRead() = assertNull(Barcodes.read(IntArray(300 * 300) { -1 }, 300, 300))

    @Test fun typedNumbers() {
        assertEquals(card, Barcodes.typed("1234-5678 9012 3456"))
        assertEquals("EAN_13", Barcodes.typed("8801234567893")?.format)
        assertEquals("CODE_128", Barcodes.typed("8801234567890")?.format, "검사 숫자가 틀리면 EAN이 아니다")
        assertNull(Barcodes.typed("12"))
        assertNull(Barcodes.typed("한글번호"))
        assertEquals("1234 5678 9012 3456", card.label)
        assertFalse("1234" in card.toString())
    }
}

class BarcodeDeskTest {
    private val a = Barcode("CODE_128", "11112222")
    private val b = Barcode("CODE_128", "33334444")
    private fun kt(place: String, code: Barcode? = null) = Perk("kt$place", PerkKind.MEMBERSHIP, "KT 멤버십", "천 원당 100원 할인", listOf(place), code = code)
    private fun save(book: PerkBook, name: String, code: Barcode, kind: PerkKind? = null, changing: Boolean = false) =
        BarcodeDesk.save(book, name, kind, code, changing, "KT 멤버십", DAY, 1) { "new${book.perks.size}" }

    @Test fun codeIsAttachedAndSharedBySameName() {
        val saved = save(PerkBook(listOf(kt("GS25"), kt("CGV"))), "KT멤버십", a).book
        assertEquals(2, saved.perks.size)
        val shown = assertIs<BarcodeShow.Code>(BarcodeDesk.show(saved, "KT 멤버십 CGV", DAY))
        assertEquals(a, shown.code)
        assertTrue(saved.perks.all { BarcodeDesk.owner(saved, it) != null })
        // 바코드가 든 쪽을 지워도 남은 쪽에서 쓸 수 있다.
        val left = PerkDesk.remove(saved, saved.perks.single { it.hasCode }.id)
        assertEquals(a, left.perks.single().code)
    }

    @Test fun codeAloneBecomesAPerkAndIsFilledLater() {
        val alone = save(PerkBook(), "이마트 포인트", a)
        assertEquals("이마트 포인트: 바코드", PerkDesk.line(alone.perk, DAY))
        assertTrue(PerkDesk.usable(alone.book, "편의점", null, DAY, broad = true).isEmpty(), "어디서 쓰는지 모르는 것을 아무 데서나 권하지 않는다")
        val filled = PerkDesk.run(alone.book, Action.SavePerk(PerkKind.POINT, "이마트 포인트", "0.1% 적립", listOf("이마트")), DAY, 2) { "x" }.book!!
        assertEquals(a, filled.perks.single().code)
        assertEquals("0.1% 적립", filled.perks.single().benefit)
    }

    @Test fun differentNumberMeansItChanges() {
        val once = save(PerkBook(listOf(kt("GS25"))), "KT 멤버십", a)
        assertFalse(save(once.book, "KT 멤버십", a).perk.changing)
        val twice = save(once.book, "KT 멤버십", b)
        assertTrue(twice.perk.changing)
        assertIs<BarcodeShow.InApp>(BarcodeDesk.show(twice.book, "KT", DAY))
        assertTrue(save(PerkBook(), "KT 멤버십", a, changing = true).perk.changing)
    }

    @Test fun couponsWithDifferentNumbersAreDifferentCoupons() {
        val one = save(PerkBook(), "커피 쿠폰", a, PerkKind.COUPON).book
        val two = save(one, "커피 쿠폰", b, PerkKind.COUPON)
        assertEquals(listOf(a, b), two.book.perks.map { it.code })
        assertFalse(two.perk.changing)
        assertTrue("여러 개" in assertIs<BarcodeShow.No>(BarcodeDesk.show(two.book, "커피 쿠폰", DAY)).why)
        // 하나를 쓰고 지워도 번호가 다른 쿠폰으로 옮겨 가지 않는다.
        assertEquals(listOf(b), PerkDesk.remove(two.book, one.perks.single().id).perks.map { it.code })
    }

    @Test fun newCouponWithoutCodeGetsTheCode() {
        val book = PerkBook(listOf(Perk("old", PerkKind.COUPON, "커피 쿠폰", "1+1", code = a), Perk("new", PerkKind.COUPON, "커피 쿠폰", "4천 원 할인")))
        val s = save(book, "커피 쿠폰", b)
        assertEquals("new", s.perk.id)
        assertEquals(listOf(a, b), s.book.perks.map { it.code })
    }

    @Test fun reasonsWhenThereIsNothingToShow() {
        fun why(book: PerkBook, t: String) = assertIs<BarcodeShow.No>(BarcodeDesk.show(book, t, DAY)).why
        assertTrue(why(PerkBook(), "KT").startsWith("오류"))
        assertTrue("저장한 바코드가 없음" in why(PerkBook(listOf(kt("GS25"))), "KT"))
        assertTrue("끝났음" in why(PerkBook(listOf(Perk("c", PerkKind.COUPON, "쿠폰", "1+1", until = "2026-12-27", code = a))), "쿠폰"))
    }

    @Test fun numberNeverReachesTheAi() {
        val book = PerkBook(listOf(kt("GS25", a)))
        val told = PerkDesk.run(book, Action.FindPerk("GS25"), DAY, 1) { "x" }.reply
        assertTrue("바코드 있음" in told && "1111" !in told, told)
        assertTrue("1111" !in book.toString())
        assertEquals(book, PerkBook.decode(book.encode()), "저장 파일에는 남는다")
    }

    @Test fun comparesWithoutTellingTheNumber() {
        val a = Barcode("QR_CODE", "1111222233334444")
        val b = Barcode("QR_CODE", "5555666677778888")
        fun p(name: String, code: Barcode?, changing: Boolean = false) = Perk(name, PerkKind.MEMBERSHIP, name, "", code = code, changing = changing)
        val book = PerkBook(listOf(p("다이소 멤버십", a), p("씨유 멤버십", null), p("페이 멤버십", null, changing = true)))
        fun run(target: String, seen: List<Barcode>, down: Boolean = false) =
            BarcodeDesk.compare(book, target, seen, down, DAY).also { assertFalse("1111" in it || "5555" in it, it) }
        assertTrue(run("다이소 멤버십", listOf(b, a)).startsWith("같음"))
        assertTrue(run("다이소 멤버십", listOf(a.copy(format = "CODE_128"))).startsWith("같음"))
        assertFalse("바뀌는" in run("다이소 멤버십", listOf(b)))
        run("다이소 멤버십", listOf(b), down = true).let { assertTrue(it.startsWith("다름") && "바뀌는" in it, it) }
        assertTrue("못 찾음" in run("다이소 멤버십", emptyList()))
        assertTrue("저장한 바코드가 없음" in run("씨유 멤버십", listOf(a)))
        assertTrue("바뀌는" in run("페이 멤버십", listOf(a)))
        assertTrue("다이소 멤버십" in run("넷플릭스", listOf(a)))
    }

    @Test fun readsEveryCodeOnTheScreen() {
        val qr = Barcode("QR_CODE", "MEMBER-1")
        val bar = Barcode("CODE_128", "1234567890123456")
        assertEquals(listOf(bar, qr), Barcodes.readAll(screen(1080, 1400, Triple(qr, 200, 100), Triple(bar, 200, 800)), 1080, 1400))
    }

    @Test fun countdownAndRoutine() {
        assertTrue(BarcodeDesk.countsDown(listOf("KT 멤버십", "남은시간 02:59")))
        assertTrue(BarcodeDesk.countsDown(listOf("2분 30초")))
        assertTrue(BarcodeDesk.countsDown(listOf("멤버십 QR", "제한 시간", "10:00")))
        assertTrue(BarcodeDesk.countsDown(listOf("멤버십 QR", "00:54")))
        assertFalse(BarcodeDesk.countsDown(listOf("09:30", "10:00 ~ 22:00", "12:05")))
        assertFalse(BarcodeDesk.countsDown(listOf("KT 멤버십", "유효기간 2026-12-31", "오후 3:20")))
        fun r(name: String, pkg: String) = Routine(name, name, listOf(name), pkg, emptyList())
        val routines = listOf(r("인강", "a"), r("KT멤버십 혜택", "kt"), r("KT 멤버십 바코드", "kt"), r("내 바코드", "cu"))
        assertEquals("KT 멤버십 바코드", BarcodeDesk.routineFor(kt("GS25"), "kt", routines)?.name)
        assertEquals("내 바코드", BarcodeDesk.routineFor(Perk("c", PerkKind.POINT, "씨유", ""), "cu", routines)?.name)
        assertNull(BarcodeDesk.routineFor(Perk("c", PerkKind.POINT, "씨유", ""), null, routines))
    }
}
