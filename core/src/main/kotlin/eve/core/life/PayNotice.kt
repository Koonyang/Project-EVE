package eve.core.life

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.Serializable

/** 카드 결제인지, 나중에 통신요금에 합쳐지는 휴대폰 결제인지. */
@Serializable
enum class PayKind { CARD, PHONE }

/** 결제 문자에서 꺼낸 것. 이름·카드 번호·주문번호·링크는 담지 않는다. */
@Serializable
data class Payment(
    val issuer: String,
    val kind: PayKind,
    /** 못 읽었으면 빈 글. */
    val shop: String,
    /** 외화만 적혀 있으면 0. */
    val won: Long,
    /** YYYY-MM-DD */
    val date: String,
    /** HH:mm */
    val time: String,
    val canceled: Boolean = false,
    val months: Int? = null,
    /** "USD 12.00"처럼 적힌 그대로. */
    val foreign: String? = null,
    /** 본 적 있는 모양과 딱 맞는지. 아니면 읽은 값을 보여 주고 묻는다. */
    val sure: Boolean = false,
) {
    /** 같은 문자가 다시 와도 한 번만 적게 하는 표식. */
    val mark: String get() = listOf(issuer, kind, shop, won, foreign, date, time, canceled).joinToString("|")
}

sealed interface PayRead {
    data class Paid(val payment: Payment) : PayRead
    /** 거절된 결제. 적을 것은 없지만 결제 문자라 AI에 보내지도 않는다. */
    data object Rejected : PayRead
}

/** 결제 문자를 폰 안에서 정해진 규칙으로 읽는다. AI를 쓰지 않는다. */
object PayNotice {
    private const val WON = """(\d{1,3}(?:,\d{3})+|\d+)\s*원"""
    private const val WHEN = """(\d{1,2})/(\d{1,2})\s+(\d{1,2}):(\d{2})"""
    private val WEB = Regex("""^\s*\[(?:Web발신|국제발신)]\s*""")
    private val NOT_PAY = Regex("""\(광고\)|\[광고]|인증\s*번호|대출""")

    /** 줄바꿈이 빈칸으로 바뀌어 와도 맞는다. */
    private val NH = Regex("""^(NH카드)\S*?승인\s+\S+\s+$WON\s*\(일시불\)\s+$WHEN\s+([^\n]+)""")

    private val PHONE_HEAD = Regex("""콘텐츠\s*이용료|휴대폰\s*결제|소액\s*결제""")
    private val PHONE_WON = Regex("""금액\s*[:：]\s*$WON""")
    private val PHONE_SHOP = Regex("""상품명\s*[:：]\s*([^\n]+?)\s*(?=\n|\s\*\s|$)""")
    private val PHONE_WHEN = Regex("""(?:구매|결제|이용)일시\s*[:：]\s*(\d{4})[/.-](\d{1,2})[/.-](\d{1,2})\s+(\d{1,2}):(\d{2})""")

    private val CARD_HEAD = Regex("""([가-힣A-Za-z]{0,10}(?:카드|체크|페이|은행))[^\n]*?(승인|취소|거절)""")
    private val REJECTED = Regex("""거절|승인\s*불가|승인\s*실패|미승인|한도\s*초과|잔액\s*부족""")
    private val CANCELED = Regex("""취소""")
    private val AT = Regex("""(?<![\d/])$WHEN(?!\d)""")
    private val EXTRA = Regex("""(?:누적|잔액|잔여|한도|총)[^\d\n]{0,12}[\d,]+\s*원?""")
    private val AMOUNT = Regex("""(?<![\d,.])$WON""")
    private val MONTHS = Regex("""(?<!\d)(\d{1,2})\s*개월""")
    private val FOREIGN = Regex("""(?:USD|JPY|EUR|CNY|GBP|HKD|TWD|THB|VND|AUD|CAD|SGD|US\$|\$|€|¥|£)\s*\d[\d,.]*|\d[\d,.]*\s*(?:USD|JPY|EUR|CNY|GBP|HKD|TWD|THB|VND|AUD|CAD|SGD|달러|유로|엔(?![가-힣]))""")
    private val NOISE = Regex("""https?://|^\s*$""")

    /** 결제 문자가 아니면 null. */
    fun read(body: String, receivedAt: LocalDateTime): PayRead? {
        val text = body.replace("\r", "").replace(WEB, "").trim()
        if (text.isEmpty() || NOT_PAY.containsMatchIn(text)) return null
        return phone(text, receivedAt) ?: card(text, receivedAt)
    }

    private fun phone(text: String, at: LocalDateTime): PayRead? {
        val head = text.lineSequence().first().take(60)
        if (!PHONE_HEAD.containsMatchIn(head)) return null
        val won = PHONE_WON.find(text)?.let { won(it.groupValues[1]) } ?: return null
        if (REJECTED.containsMatchIn(head)) return PayRead.Rejected
        val shop = PHONE_SHOP.find(text)?.groupValues?.get(1).orEmpty().substringBefore(" (").let(::shopName)
        val time = PHONE_WHEN.find(text)?.groupValues?.drop(1)?.map { it.toInt() }
            ?.let { (y, m, d, h, min) -> runCatching { LocalDateTime.of(y, m, d, h, min) }.getOrNull() }
            ?.let { notFuture(it, at) }
        // 본문에는 "결제취소 문의" 같은 안내가 늘 있어서 첫 줄만 본다.
        val canceled = CANCELED.containsMatchIn(head)
        return paid("휴대폰 결제", PayKind.PHONE, shop, won, time ?: at, canceled, sure = !canceled && time != null && "이용료" in head)
    }

    private fun card(text: String, at: LocalDateTime): PayRead? {
        val rejected = REJECTED.containsMatchIn(text)
        if (!rejected) NH.find(text)?.let { m ->
            val (issuer, amount, mo, d, h, min, rest) = m.destructured
            val time = nearestPast(mo, d, h, min, at)
            val won = won(amount)
            if (time != null && won != null) return paid(issuer, PayKind.CARD, shopName(rest), won, time, canceled = false, sure = true)
        }
        val head = CARD_HEAD.find(text) ?: return null
        val whenMatch = AT.find(text) ?: return if (rejected && AMOUNT.containsMatchIn(text)) PayRead.Rejected else null
        val plain = text.replace(EXTRA, " ")
        val foreign = FOREIGN.find(plain)?.value?.trim()
        val won = AMOUNT.findAll(plain).firstNotNullOfOrNull { won(it.groupValues[1]) }
        if (won == null && foreign == null) return null
        if (rejected) return PayRead.Rejected
        val (mo, d, h, min) = whenMatch.destructured
        val time = nearestPast(mo, d, h, min, at) ?: return null
        val after = text.substring(whenMatch.range.last + 1).replace(EXTRA, " ")
        val shop = after.lineSequence().map { it.trim() }.firstOrNull { !NOISE.containsMatchIn(it) && !AMOUNT.containsMatchIn(it) }.orEmpty()
        return paid(head.groupValues[1], PayKind.CARD, shopName(shop), won ?: 0, time, CANCELED.containsMatchIn(text.substring(0, whenMatch.range.first)),
            months = MONTHS.find(plain)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 1 }, foreign = foreign)
    }

    private fun paid(
        issuer: String, kind: PayKind, shop: String, won: Long, time: LocalDateTime, canceled: Boolean,
        months: Int? = null, foreign: String? = null, sure: Boolean = false,
    ) = PayRead.Paid(Payment(issuer, kind, shop, won, time.toLocalDate().toString(), "%02d:%02d".format(time.hour, time.minute),
        canceled, months, foreign, sure && shop.isNotEmpty()))

    /** 잘린 가게 이름("스타벅…")은 못 읽은 것으로 친다. */
    private fun shopName(raw: String): String =
        raw.replace(EXTRA, " ").trim().takeUnless { it.endsWith("…") || it.endsWith("...") }.orEmpty().take(60)

    private fun won(s: String) = s.replace(",", "").toLongOrNull()?.takeIf { it > 0 }

    /** 연도가 없으니 받은 때보다 늦지 않은 가장 가까운 해로 본다. 시계가 조금 다른 건 봐준다. */
    private fun nearestPast(mo: String, d: String, h: String, min: String, at: LocalDateTime): LocalDateTime? =
        (0..4).firstNotNullOfOrNull { back ->
            runCatching { LocalDate.of(at.year - back + if (at.monthValue == 12 && mo.toInt() == 1) 1 else 0, mo.toInt(), d.toInt()).atTime(LocalTime.of(h.toInt(), min.toInt())) }
                .getOrNull()?.let { notFuture(it, at) }
        }

    private fun notFuture(t: LocalDateTime, at: LocalDateTime): LocalDateTime? = when {
        t <= at -> t
        t <= at.plusHours(1) -> at
        else -> null
    }
}
