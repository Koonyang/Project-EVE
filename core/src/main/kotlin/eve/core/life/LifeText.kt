package eve.core.life

import eve.core.card.BarCard
import eve.core.card.BarRow
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.abs

/** 물어본 내용. 지출이면 category·word로, 측정값이면 name으로 거른다. */
data class LifeQuery(
    val kind: LifeKind,
    val period: LifePeriod,
    val name: String? = null,
    val category: SpendCategory? = null,
    val word: String? = null,
    val compare: Boolean = false,
    val list: Boolean = false,
)

/** 기록장의 답 문장. 숫자는 모두 여기서 만든다(AI가 옮기다 틀리지 않게). */
object LifeText {
    const val MAX_LIST = 20
    const val ALREADY_PAID = "결제 문자로 이미 적혀 있"

    fun won(v: Double): String = "%,d원".format(v.toLong())

    fun amount(v: Double, unit: String): String = when {
        unit == "원" -> won(v)
        unit == "분" && abs(v) >= 60 && v % 1.0 == 0.0 -> (v.toLong() / 60).let { h -> "${h}시간" + (v.toLong() % 60).let { if (it == 0L) "" else " ${abs(it)}분" } }
        else -> number(v) + unit
    }

    fun value(e: LifeEntry): String = amount(e.value, e.unit)

    fun line(e: LifeEntry): String = "${e.day.monthValue}/${e.day.dayOfMonth} ${e.name} ${value(e)}" + (e.category?.let { "(${it.label})" } ?: "")

    fun logged(e: LifeEntry, today: LocalDate): String {
        val day = when (e.day) {
            today -> ""
            today.minusDays(1) -> "어제 "
            else -> "${e.day.monthValue}월 ${e.day.dayOfMonth}일 "
        }
        if (e.kind == LifeKind.MEASURE) return "$day${e.name} ${value(e)} 적었어요."
        val what = if (e.name == e.category?.label) e.name else "${e.name}, ${e.category?.label}"
        return if (e.value < 0) "$day$what ${won(-e.value)} 환불로 적었어요." else "$day$what ${won(e.value)} 적었어요."
    }

    /** 결제 문자를 적은 뒤 알림 글. 가게와 금액은 제목에 있다. */
    fun pay(e: LifeEntry): String = e.category?.label.orEmpty().let { "$it${ro(it)} 적었어요." }
    fun alreadyPaid(e: LifeEntry): String = "${value(e)}은 ${ALREADY_PAID}어요(${e.name}). 따로 적을까요?"
    fun edited(e: LifeEntry): String = "${line(e)}${ro(line(e))} 고쳤어요."
    fun deleted(e: LifeEntry): String = "${line(e)} 기록을 지웠어요."

    fun answer(book: LifeBook, q: LifeQuery, today: LocalDate): String {
        val matched = book.entries.filter { it.kind == q.kind && matches(it, q) }
        val (unit, same) = sameUnit(matched)
        val range = q.period.range(today)
        val now = same.filter { it.day in range }
        val what = q.word ?: q.category?.label ?: q.name ?: "지출"
        if (now.isEmpty()) {
            val last = same.lastOrNull() ?: return "$what 기록이 아직 없어요."
            return "${q.period.label()} $what 기록은 없어요. 마지막은 ${line(last)}${ye(line(last))}."
        }
        val out = StringBuilder(if (q.kind == LifeKind.SPEND || LifeUnits.summed(unit!!)) total(now, q, what, unit!!) else level(now, q, what, unit))
        if (q.compare) q.period.before(today)?.let { out.append(' ').append(compared(same, now, it, q, unit)) }
        if (q.list) {
            out.append(" 내역은 ").append(now.takeLast(MAX_LIST).reversed().joinToString(", ") { line(it) })
            if (now.size > MAX_LIST) out.append(" 등")
            out.append(ye(line(now.takeLast(MAX_LIST).first())).let { if (now.size > MAX_LIST) "이에요." else "$it." })
        }
        return out.toString()
    }

    /** 단위가 다르면 더하지 않는다. 가장 최근에 쓴 단위로만, 오래된 것부터. */
    private fun sameUnit(es: List<LifeEntry>): Pair<String?, List<LifeEntry>> {
        val unit = es.maxWithOrNull(compareBy({ it.date }, { it.at }))?.unit
        return unit to es.filter { it.unit == unit }.sortedWith(compareBy({ it.date }, { it.at }))
    }

    /** [answer]와 같은 것을 한눈에 보는 카드. 그 기간에 기록이 없으면 null. */
    fun card(book: LifeBook, q: LifeQuery, today: LocalDate): BarCard? {
        val (unit, same) = sameUnit(book.entries.filter { it.kind == q.kind && matches(it, q) })
        val range = q.period.range(today)
        val now = same.filter { it.day in range }.ifEmpty { return null }
        val spend = q.kind == LifeKind.SPEND
        val label = "${q.period.label()} ${q.word ?: q.category?.label ?: q.name ?: "지출"}"
        val big = if (spend || LifeUnits.summed(unit!!)) amount(sum(now), unit!!) else value(now.last())
        val parts = now.groupBy { it.category }.map { (c, es) -> (c?.label ?: "기타") to sum(es) }.sortedByDescending { it.second }
        val rows = if (spend && !q.list && q.category == null && q.word == null && parts.size > 1) {
            val top = parts.first().second
            parts.map { (name, v) -> BarRow(name, won(v), if (top > 0) (v / top).toFloat().coerceIn(0f, 1f) else null) }
        } else now.takeLast(MAX_LIST).reversed().map { e ->
            val day = "${e.day.monthValue}/${e.day.dayOfMonth}"
            if (spend) BarRow(e.name, "$day ${value(e)}") else BarRow(day, value(e))
        }
        return BarCard(label, big, rows)
    }

    private fun matches(e: LifeEntry, q: LifeQuery): Boolean {
        fun String.squash() = replace(" ", "").lowercase()
        return (q.category == null || e.category == q.category) &&
            (q.word == null || q.word.squash() in e.name.squash() || e.shop?.squash()?.contains(q.word.squash()) == true) &&
            (q.name == null || q.name.squash() == e.name.squash())
    }

    private fun total(now: List<LifeEntry>, q: LifeQuery, what: String, unit: String): String {
        val sum = "${q.period.label()} $what${eun(what)} ${now.size}건, ${amount(sum(now), unit)}${ye(unit)}."
        if (q.kind != LifeKind.SPEND || q.category != null || q.word != null) return sum
        val parts = now.groupBy { it.category }.map { (c, es) -> (c?.label ?: "기타") to sum(es) }.sortedByDescending { it.second }
        return if (parts.size < 2) sum else sum + " " + parts.take(3).joinToString(", ") { "${it.first} ${won(it.second)}" } + " 순이에요."
    }

    private fun level(now: List<LifeEntry>, q: LifeQuery, what: String, unit: String): String {
        val first = now.first(); val last = now.last()
        if (now.size == 1) return "${q.period.label()} $what${eun(what)} ${last.day.monthValue}월 ${last.day.dayOfMonth}일 ${value(last)} 하나예요."
        val diff = round(last.value - first.value)
        val change = when { diff > 0 -> "${amount(diff, unit)} 늘었어요."; diff < 0 -> "${amount(-diff, unit)} 줄었어요."; else -> "그대로예요." }
        return "${q.period.label()} $what${eun(what)} 처음 ${value(first)}, 마지막 ${value(last)}${ro(value(last))} $change " +
            "최저 ${amount(now.minOf { it.value }, unit)}, 최고 ${amount(now.maxOf { it.value }, unit)}, 평균 ${amount(average(now), unit)}${ye(unit)}."
    }

    private fun compared(all: List<LifeEntry>, now: List<LifeEntry>, b: Before, q: LifeQuery, unit: String): String {
        val old = all.filter { it.day in b.range }
        if (old.isEmpty()) return "${b.label} 기록은 없어서 비교할 수 없어요."
        val sums = q.kind == LifeKind.SPEND || LifeUnits.summed(unit)
        fun v(es: List<LifeEntry>) = if (sums) sum(es) else average(es)
        val kind = if (sums) "" else " 평균"
        val diff = round(v(now) - v(old))
        val change = when { diff > 0 -> "${amount(diff, unit)} 늘었어요."; diff < 0 -> "${amount(-diff, unit)} 줄었어요."; else -> "똑같아요." }
        val base = "${b.label}$kind ${amount(v(old), unit)}보다 $change".replace("보다 똑같아요", "${wa(unit)} 똑같아요")
        val whole = b.whole?.let { w -> all.filter { it.day in w } }.orEmpty()
        return if (whole.size == old.size) base else base + " ${b.wholeLabel}$kind${eun(kind.ifEmpty { "전체" })} ${amount(v(whole), unit)}${ye(unit)}."
    }

    private fun sum(es: List<LifeEntry>) = es.fold(BigDecimal.ZERO) { a, e -> a + BigDecimal.valueOf(e.value) }.toDouble()
    private fun average(es: List<LifeEntry>) = round(sum(es) / es.size, 1)
    private fun round(v: Double, scale: Int = 3) = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).toDouble()
    private fun number(v: Double): String = BigDecimal.valueOf(v).stripTrailingZeros().let { if (it.scale() <= 0) "%,d".format(it.toLong()) else it.toPlainString() }

    /** 마지막 글자의 받침. 숫자·영문 단위는 읽는 소리로 본다. */
    private fun batchim(s: String): Boolean {
        val c = s.trimEnd(')', ' ').lastOrNull() ?: return false
        return when {
            c in '가'..'힣' -> (c - '가') % 28 != 0
            s.endsWith("kg") -> true
            s.endsWith("km") || s.endsWith("cm") -> false
            s.endsWith("ml") || s.endsWith("kcal") -> true.takeIf { s.endsWith("kcal") } ?: false
            c.isDigit() -> c in "013678"
            else -> false
        }
    }
    private fun eun(s: String) = if (batchim(s)) "은" else "는"
    private fun ye(s: String) = if (batchim(s)) "이에요" else "예요"
    private fun wa(s: String) = if (batchim(s)) "과" else "와"
    private fun ro(s: String): String {
        val c = s.trimEnd(')', ' ').lastOrNull()
        val rieul = (c != null && c in '가'..'힣' && (c - '가') % 28 == 8) || s.endsWith("kcal")
        return if (batchim(s) && !rieul) "으로" else "로"
    }

    /** 반말로. 문장 끝만 바꾼다. */
    fun casual(text: String): String = text.replace(Regex("이에요\\.")) { "이야." }.replace(Regex("예요\\.")) { "야." }.replace(Regex("요([.?])")) { it.groupValues[1] }
}
