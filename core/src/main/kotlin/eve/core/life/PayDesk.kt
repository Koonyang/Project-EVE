package eve.core.life

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.Serializable

/** 묻는 까닭. 여러 개면 앞의 것부터 묻는다. */
@Serializable
enum class PayAsk { CANCEL, FOREIGN, INSTALLMENT, SHAPE, SHOP, SENDER, SAME, BILL }

/** 아직 답을 못 들은 결제. 답할 때까지 기록장 파일에 함께 둔다. */
@Serializable
data class PendingPay(val id: String, val at: Long, val payment: Payment, val why: PayAsk, val sender: String)

/** 묻는 말과 두 답. yes가 null이면 적을 수 없는 것(외화)이라 확인만 한다. */
data class PayQuestion(val title: String, val text: String, val yes: String?, val no: String)

/** 결제 문자를 기록장에 옮기는 판단. 저장은 app이 한다. */
object PayDesk {
    private const val DAY_MS = 24L * 3600 * 1000
    private const val MARK_DAYS = 30L
    private const val CANCEL_DAYS = 120L
    private const val MAX_PENDING = 100
    private val TELECOM = Regex("""(?<![A-Z])KT(?![A-Z&])|케이티(?!엑스|앤지)|SKT|SK\s*텔레콤|LG\s*(유플러스|U\+)|통신\s*요금|휴대폰\s*요금""", RegexOption.IGNORE_CASE)

    /** logged나 ask 중 하나만 있다. dropped는 취소돼서 더 물을 필요가 없어진 것. */
    data class Got(val book: LifeBook, val logged: LifeEntry? = null, val ask: PendingPay? = null, val dropped: String? = null)
    /** trust는 앞으로 바로 적어도 된다고 허락한 보낸 사람. */
    data class Answered(val book: LifeBook, val reply: String, val trust: String? = null, val next: PendingPay? = null)

    /** 이미 다룬 문자면 null. */
    fun receive(book: LifeBook, p: Payment, sender: String, trusted: Boolean, now: Long, id: String): Got? {
        if (p.mark in book.marks) return null
        val marked = book.copy(marks = book.marks.filterValues { now - it < MARK_DAYS * DAY_MS } + (p.mark to now))
        if (p.canceled) {
            // 아직 적지도 않은 결제가 취소됐으면 둘 다 없던 일이다.
            marked.asks.lastOrNull { !it.payment.canceled && it.payment.won == p.won && it.payment.shop == p.shop && p.shop.isNotEmpty() }
                ?.let { return Got(marked.copy(asks = marked.asks - it), dropped = it.id) }
        }
        val why = check(marked, p, trusted, null)
        if (why == null) return entry(marked, p, p.won, now, id).let { Got(LifeLog.put(marked, it), logged = it) }
        val ask = PendingPay(id, now, p, why, sender)
        return Got(marked.copy(asks = (marked.asks + ask).takeLast(MAX_PENDING)), ask = ask)
    }

    /** 답을 듣고 할 일. 이미 답한 것이면 null. */
    fun answer(book: LifeBook, id: String, yes: Boolean, now: Long): Answered? {
        val ask = book.asks.firstOrNull { it.id == id } ?: return null
        val rest = book.copy(asks = book.asks.filterNot { it.id == id })
        val p = ask.payment
        val skipped = Answered(rest, "적지 않았어요.")
        fun log(won: Long, trust: String? = null) = entry(rest, p, won, now, id).let { Answered(LifeLog.put(rest, it), LifeText.pay(it), trust) }
        /** 값은 맞다고 했으니, 겹치는지만 더 본다. */
        fun more(trust: String?, after: PayAsk): Answered {
            val why = check(rest, p, trusted = true, after = after) ?: return log(p.won, trust)
            val next = ask.copy(why = why)
            return Answered(rest.copy(asks = rest.asks + next), "하나만 더 확인할게요.", trust, next)
        }
        return when (ask.why) {
            PayAsk.FOREIGN -> skipped
            PayAsk.CANCEL -> {
                val old = original(rest, p)
                when {
                    !yes -> Answered(rest, if (old != null) "그대로 뒀어요." else "적지 않았어요.")
                    old != null -> Answered(LifeLog.remove(rest, old.id), LifeText.deleted(old))
                    else -> log(-p.won)
                }
            }
            PayAsk.INSTALLMENT, PayAsk.SHAPE, PayAsk.SHOP -> if (yes) more(null, PayAsk.SENDER) else skipped
            PayAsk.SENDER -> if (yes) more(ask.sender, PayAsk.SENDER) else skipped
            PayAsk.SAME -> {
                val same = spoken(rest, p)
                if (yes && same != null) Answered(LifeLog.put(rest, same.copy(shop = p.shop.ifEmpty { null }, pay = p.kind)), "같은 결제로 묶었어요.")
                else more(null, PayAsk.SAME)
            }
            PayAsk.BILL -> {
                val left = p.won - inBill(rest, p).sumOf { it.value }.toLong()
                if (!yes) log(p.won) else if (left > 0) log(left) else Answered(rest, "이미 다 적혀 있어서 적지 않았어요.")
            }
        }
    }

    fun question(book: LifeBook, a: PendingPay): PayQuestion {
        val p = a.payment
        val day = LocalDate.parse(p.date).let { "${it.monthValue}/${it.dayOfMonth}" }
        val amount = if (p.won > 0) LifeText.won(p.won.toDouble()) else p.foreign.orEmpty()
        val title = "$day ${p.shop.ifEmpty { p.issuer }} $amount"
        return when (a.why) {
            PayAsk.CANCEL -> original(book, p)?.let { PayQuestion("$title 취소", "${LifeText.line(it)} 기록을 지울까요?", "지우기", "그대로 두기") }
                ?: PayQuestion("$title 취소", "적어 둔 결제가 없어요. 환불로 적을까요?", "환불로 적기", "안 적기")
            PayAsk.FOREIGN -> if (p.won > 0) PayQuestion(title, "해외 결제예요(${p.foreign}). 실제 청구액은 다를 수 있어요. \"${p.shop.ifEmpty { "해외 결제" }} 만 원\"처럼 말로 적어 주세요.", null, "확인")
                else PayQuestion(title, "해외 결제라 원화 금액을 몰라요. \"${p.shop.ifEmpty { "해외 결제" }} 만 원\"처럼 말로 적어 주세요.", null, "확인")
            PayAsk.INSTALLMENT -> PayQuestion(title, "${p.months}개월 할부예요. 전체 금액으로 적을까요?", "적기", "안 적기")
            PayAsk.SHAPE -> PayQuestion(title, "처음 보는 모양의 결제 문자예요. 이대로 적을까요?", "적기", "안 적기")
            PayAsk.SHOP -> PayQuestion(title, "어디서 썼는지 못 읽었어요. 이대로 적을까요?", "적기", "안 적기")
            PayAsk.SENDER -> PayQuestion(title, "${a.sender}에서 온 첫 결제 문자예요. 적고, 앞으로 이 번호는 바로 적을까요?", "적기", "안 적기")
            PayAsk.SAME -> PayQuestion(title, spoken(book, p)?.let { "아까 적은 ${LifeText.line(it)} 기록과 같은 거예요?" } ?: "말로 적은 기록과 같은 거예요?", "같은 거예요", "따로 적기")
            PayAsk.BILL -> LifeText.won(inBill(book, p).sumOf { it.value }).let { PayQuestion(title, "통신요금이면 지난달 휴대폰 결제 ${it}이 들어 있을 수 있어요. 빼고 적을까요?", "빼고 적기", "그대로 적기") }
        }
    }

    private fun check(book: LifeBook, p: Payment, trusted: Boolean, after: PayAsk?): PayAsk? =
        PayAsk.entries.filter { after == null || it > after }.firstOrNull { why ->
            when (why) {
                PayAsk.CANCEL -> p.canceled
                PayAsk.FOREIGN -> p.foreign != null
                PayAsk.INSTALLMENT -> p.months != null
                PayAsk.SHOP -> p.shop.isEmpty()
                PayAsk.SHAPE -> !p.sure && p.shop.isNotEmpty()
                PayAsk.SENDER -> !trusted
                PayAsk.SAME -> spoken(book, p) != null
                PayAsk.BILL -> inBill(book, p).isNotEmpty()
            }
        }

    /** 같은 날 말로 적어 둔 같은 금액. */
    private fun spoken(book: LifeBook, p: Payment): LifeEntry? =
        book.entries.filter { it.kind == LifeKind.SPEND && it.pay == null && it.date == p.date && it.value == p.won.toDouble() }.maxByOrNull { it.at }

    private fun original(book: LifeBook, p: Payment): LifeEntry? {
        val from = LocalDate.parse(p.date).minusDays(CANCEL_DAYS).toString()
        return book.entries.filter { it.pay == p.kind && it.shop == p.shop && it.value == p.won.toDouble() && it.date in from..p.date }.maxByOrNull { it.at }
    }

    /** 통신요금에는 보통 지난달 휴대폰 결제가 합쳐져 나온다. 금액이 안 맞으면 다른 것으로 본다. */
    private fun inBill(book: LifeBook, p: Payment): List<LifeEntry> {
        if (p.kind != PayKind.CARD || !TELECOM.containsMatchIn(p.shop)) return emptyList()
        val month = YearMonth.from(LocalDate.parse(p.date)).minusMonths(1)
        val used = book.entries.filter { it.pay == PayKind.PHONE && YearMonth.from(it.day) == month }
        return if (used.sumOf { it.value } in 1.0..p.won.toDouble()) used else emptyList()
    }

    private fun entry(book: LifeBook, p: Payment, won: Long, now: Long, id: String) = LifeEntry(
        id, p.date, now, LifeKind.SPEND, p.shop.ifEmpty { "${p.issuer} 결제".replace("결제 결제", "결제") }, won.toDouble(), "원",
        ShopCategory.of(p.shop, book.shops), shop = p.shop.ifEmpty { null }, pay = p.kind,
    )
}

/** 가게 이름으로 분류를 정한다. 사용자가 바꾼 가게가 먼저다. */
object ShopCategory {
    private val WORDS = listOf(
        SpendCategory.MEDICAL to "약국|병원|의원|치과|한의원|정형외과|피부과|안과",
        SpendCategory.CULTURE to "CGV|롯데시네마|메가박스|넷플릭스|NETFLIX|유튜브|YOUTUBE|멜론|교보문고|영풍문고|예스24|알라딘|노래|PC방|피씨방",
        SpendCategory.FOOD to "편의점|GS\\s?25|지에스25|(?<![A-Z])CU(?![A-Z])|씨유|세븐일레븐|이마트|미니스톱|홈플러스|롯데마트|(?<!스)마트|슈퍼|카페|커피|스타벅스|투썸|이디야|메가엠지씨|컴포즈|빽다방|" +
            "식당|김밥|치킨|피자|버거|맥도날드|롯데리아|분식|국밥|국수|고기|베이커리|파리바게|뚜레쥬르|배달의민족|우아한형제|요기요|쿠팡이츠|휴게소",
        SpendCategory.TRANSPORT to "버스|택시|철도|코레일|KTX|SRT|지하철|티머니|캐시비|주유|주차|하이패스|카카오\\s?T(?![A-Z])|항공|렌터카|쏘카",
        SpendCategory.SHOPPING to "쿠팡|11번가|지마켓|G마켓|옥션|무신사|올리브영|다이소|백화점|아울렛|유니클로",
        SpendCategory.LIVING to "통신요금|(?<![A-Z])KT(?![A-Z&])|SKT|SK텔레콤|LG유플러스|도시가스|한국전력|전기요금|상수도|수도요금|관리비|세탁",
    ).map { (c, w) -> c to Regex(w, RegexOption.IGNORE_CASE) }

    fun key(shop: String) = shop.filterNot { it.isWhitespace() }.lowercase()
    fun of(shop: String, learned: Map<String, SpendCategory>): SpendCategory =
        learned[key(shop)] ?: WORDS.firstOrNull { it.second.containsMatchIn(shop) }?.first ?: SpendCategory.OTHER
}
