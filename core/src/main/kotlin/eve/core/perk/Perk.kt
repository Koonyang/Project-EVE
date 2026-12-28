package eve.core.perk

import eve.core.EveJson
import eve.core.life.LifeNumbers
import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
enum class PerkKind(val label: String) {
    COUPON("쿠폰"), MEMBERSHIP("멤버십"), CARD("카드"), POINT("포인트");

    companion object {
        fun of(s: String): PerkKind? = entries.firstOrNull { it.name.equals(s.trim(), ignoreCase = true) || it.label == s.trim() }
    }
}

/** 혜택 하나. */
@Serializable
data class Perk(
    val id: String,
    val kind: PerkKind,
    val name: String,
    /** 사람이 말한 그대로. 숫자는 [Benefit]이 읽는다. 예: "천 원당 100원 할인". 바코드만 저장했으면 빈 글. */
    val benefit: String,
    /** 쓸 수 있는 곳. 비어 있으면 어디서나. */
    val places: List<String> = emptyList(),
    /** 마지막 날 YYYY-MM-DD. */
    val until: String? = null,
    /** 앱이 확인할 수 없는 조건. 예: "전월 실적 30만 원" */
    val note: String? = null,
    /** 쓸 때 여는 앱 이름. */
    val app: String? = null,
    val at: Long = 0,
    /** 만료 알림을 어디까지 했는지. 0: 아직, 1: 며칠 전, 2: 당일. */
    val told: Int = 0,
    /** 놓쳤다고 마지막으로 알린 시각. */
    val missedAt: Long = 0,
    /** 계산대에서 찍는 바코드. AI에 보내는 글([PerkDesk.line])에는 넣지 않는다. */
    val code: Barcode? = null,
    /** 번호가 몇 분마다 바뀌는 바코드라 앱에서 봐야 하는지. */
    val changing: Boolean = false,
) {
    val hasCode: Boolean get() = code != null || changing
    val lastDay: LocalDate? get() = until?.let(LocalDate::parse)
    fun expired(today: LocalDate) = lastDay?.let { it < today } == true
    /** 쓸 곳을 안 적은 쿠폰은 그 앱의 쿠폰으로 본다. */
    val usedAt: List<String> get() = places.ifEmpty { if (kind == PerkKind.COUPON) listOfNotNull(app) else emptyList() }
}

@Serializable
data class PerkBook(val perks: List<Perk> = emptyList()) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        /** 형식이 틀리면 null. 빈 지갑으로 얼버무리면 다음 저장 때 예전 것을 덮어쓴다. */
        fun decode(json: String): PerkBook? = runCatching {
            EveJson.decodeFromString(serializer(), json).also { b -> b.perks.forEach { it.lastDay } }
        }.getOrNull()
    }
}

/** 혜택 문장에서 읽은 숫자. 못 읽으면(1+1, 무료 음료) rate와 won이 모두 null. */
data class Benefit(val rate: Double? = null, val won: Long? = null, val min: Long? = null, val max: Long? = null) {
    /** [amount]를 결제할 때 아끼는 돈. 최소 금액이 안 되면 null, 얼마인지 모르면 0. */
    fun saving(amount: Long): Long? {
        if (min != null && amount < min) return null
        val raw = won ?: rate?.let { (amount * it / 100).toLong() } ?: 0
        return minOf(raw, max ?: raw, amount)
    }

    companion object {
        private const val MONEY = """([\d,.만천백십일이삼사오육칠팔구][\d,.만천백십일이삼사오육칠팔구\s]*)원"""
        /** 결제 금액이 아니라 지난달에 얼마 썼는지를 따지는 조건. */
        private val RECORD = Regex("""(?:전월|지난\s?달|실적)[^\d만천백십원]{0,8}$MONEY(?:\s*이상)?""")
        private val PER = Regex("""$MONEY\s*당\s*$MONEY""")
        private val MIN = Regex("""$MONEY\s*(?:이상|부터|넘)""")
        private val MAX = Regex("""최대\s*$MONEY|$MONEY\s*(?:까지|한도)""")
        private val RATE = Regex("""(\d{1,3}(?:\.\d+)?)\s*(?:%|퍼센트|프로)""")
        /** "9,900원에"는 깎아 주는 돈이 아니라 파는 값이다. */
        private val WON = Regex("""$MONEY(?!\s*(?:에|짜리))""")

        fun parse(text: String): Benefit {
            var t = text.replace(RECORD, " ")
            fun take(r: Regex): List<Long?>? = r.find(t)?.let { m ->
                t = t.removeRange(m.range)
                m.groupValues.drop(1).filter { it.isNotBlank() }.map(::money)
            }
            val per = take(PER)?.let { (a, b) -> if (a != null && b != null) b * 100.0 / a else null }
            val min = take(MIN)?.first()
            val max = take(MAX)?.first()
            val rate = per ?: RATE.find(t)?.groupValues?.get(1)?.toDouble()
            return Benefit(rate, if (rate == null) take(WON)?.first() else null, min, max)
        }

        /** "쿠폰이 3천"처럼 앞말이 딸려 오면 뒤쪽부터 맞는 데까지 읽는다. */
        private fun money(s: String): Long? {
            val words = s.trim().split(Regex("\\s+"))
            return words.indices.firstNotNullOfOrNull { LifeNumbers.won(words.drop(it).joinToString(" ")) }
        }
    }
}
