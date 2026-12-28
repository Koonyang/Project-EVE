package eve.core.perk

import java.time.LocalDate

/** 주문 화면에서 읽은 것. 저장하지 않는다. */
data class Order(val amount: Long?)

/** 쇼핑·배달 앱의 주문 화면인지 폰 안에서 정해진 규칙으로 본다. AI를 쓰지 않는다. */
object Checkout {
    private const val SHOW = 3
    private val BUTTON = Regex("""(?<!재)(?<!다시 )(?:(?:결제|주문)\s?하기|원\s*(?:결제|주문))$""")
    private val DETAIL = Regex("""결제\s*(?:수단|방법)|총\s*결제|최종\s*결제|결제\s*(?:예정\s*)?금액|할인\s*쿠폰|쿠폰\s*(?:적용|할인|선택|사용)|총\s*주문\s*금액""")
    private val DONE = Regex("""(?:결제|주문)(?:이|가)?\s*(?:완료|접수)""")
    private val TOTAL = Regex("""총\s*결제|최종\s*결제|결제\s*(?:예정\s*)?금액|총\s*주문\s*금액""")
    private val WON = Regex("""(?<![\d,-])(\d{1,3}(?:,\d{3})+|\d{3,8})\s*원""")

    /** 화면 글자 한 줄씩. 주문 화면이 아니면 null. */
    fun read(lines: List<String>): Order? {
        val button = lines.firstOrNull { it.length <= 40 && BUTTON.containsMatchIn(it.trim()) } ?: return null
        if (lines.none { it != button && DETAIL.containsMatchIn(it) } || lines.any { DONE.containsMatchIn(it) }) return null
        return Order(won(button) ?: lines.indices.filter { TOTAL.containsMatchIn(lines[it]) }
            .firstNotNullOfOrNull { i -> lines.drop(i).take(3).firstNotNullOfOrNull(::won) })
    }

    private fun won(s: String) = WON.find(s)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()?.takeIf { it > 0 }

    /** 말풍선 글. 쓸 게 없으면 null. */
    fun bubble(book: PerkBook, where: String, order: Order, today: LocalDate): String? {
        val found = PerkDesk.usable(book, where, order.amount, today, broad = false).filter { it.saving != null }
        if (found.isEmpty()) return null
        val more = if (found.size > SHOW) "\n외 ${found.size - SHOW}개" else ""
        return "여기서 쓸 수 있어요\n" + found.take(SHOW).joinToString("\n") { "· ${PerkDesk.line(it.perk, today)}" } + more
    }
}
