package eve.core.life

import eve.core.EveJson
import eve.core.Near
import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
enum class LifeKind { SPEND, MEASURE }

/** 지출 분류. 매번 달라지면 합계가 틀어져서 고정해 둔다. */
@Serializable
enum class SpendCategory(val label: String) {
    FOOD("식비"), TRANSPORT("교통"), SHOPPING("쇼핑"), LIVING("생활"), MEDICAL("의료"), CULTURE("문화"), OTHER("기타");

    companion object {
        fun of(s: String?): SpendCategory? = entries.firstOrNull { it.label == s?.trim() || it.name.equals(s?.trim(), ignoreCase = true) }
    }
}

/**
 * 기록 하나. 지출의 value는 원(환불은 음수)이고 unit은 "원".
 * 측정값은 [LifeUnits]가 정한 기준 단위로 바꿔 담는다. 이름을 짧게 둔 건 수만 건을 통째로 저장해서다.
 */
@Serializable
data class LifeEntry(
    val id: String,
    /** YYYY-MM-DD */
    val date: String,
    val at: Long,
    val kind: LifeKind,
    val name: String,
    val value: Double,
    val unit: String,
    val category: SpendCategory? = null,
    /** 결제 문자에서 온 가게 이름. 이름을 바꿔도 남아 분류를 배우고 취소를 찾는 데 쓴다. */
    val shop: String? = null,
    /** 결제 문자에서 왔으면 그 종류. 말로만 적은 것은 null. */
    val pay: PayKind? = null,
) {
    val day: LocalDate get() = LocalDate.parse(date)
}

@Serializable
data class LifeBook(
    val entries: List<LifeEntry> = emptyList(),
    /** 사용자가 바꾼 가게별 분류([ShopCategory.key]). */
    val shops: Map<String, SpendCategory> = emptyMap(),
    /** 이미 다룬 결제 문자의 표식과 그때 시각. */
    val marks: Map<String, Long> = emptyMap(),
    /** 아직 답을 못 들은 결제. */
    val asks: List<PendingPay> = emptyList(),
) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        /** 형식이 틀리면 null. 빈 기록장으로 얼버무리면 다음 저장 때 예전 기록을 덮어쓴다. */
        fun decode(json: String): LifeBook? = runCatching {
            EveJson.decodeFromString(serializer(), json).also { b -> b.entries.forEach { it.day } }
        }.getOrNull()
    }
}

object LifeLog {
    const val LAST = "마지막"
    private val LAST_WORDS = setOf(LAST, "방금", "방금거", "방금것", "last")

    /**
     * 고치거나 지울 기록을 찾는다. "마지막"이면 가장 나중에 적은 것, 아니면 모든 낱말이 맞는 것들(최근 날짜부터).
     * 낱말은 이름·분류·금액·날짜(12/27, 2026-12-27)와 견준다. 내용이 똑같은 것끼리는 나중에 적은 하나만 남긴다.
     */
    fun find(book: LifeBook, target: String): List<LifeEntry> {
        if (target.replace(" ", "") in LAST_WORDS) return listOfNotNull(book.entries.maxByOrNull { it.at })
        val same = book.entries.filter { Near.norm(LifeText.line(it)) == Near.norm(target) }
        if (same.isNotEmpty()) return listOf(same.maxBy { it.at })
        val words = target.split(Regex("\\s+")).map { it.replace(",", "") }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return book.entries.filter { e ->
            val d = e.day
            val dates = setOf(e.date, "${d.monthValue}/${d.dayOfMonth}")
            val value = LifeText.value(e).replace(",", "").replace(" ", "")
            words.all { w -> w in dates || w == value || w == value.removeSuffix(e.unit) || w in e.name || e.shop?.contains(w) == true || w == e.category?.label }
        }.sortedWith(compareByDescending<LifeEntry> { it.date }.thenByDescending { it.at })
            .distinctBy { listOf(it.date, it.kind, it.name, it.value, it.unit, it.category) }
    }

    fun put(book: LifeBook, e: LifeEntry): LifeBook {
        val i = book.entries.indexOfFirst { it.id == e.id }
        if (i < 0) return book.copy(entries = book.entries + e)
        // 어디서 고치든 그 가게의 분류를 배운다.
        val learned = if (e.shop != null && e.category != null && e.category != book.entries[i].category) book.shops + (ShopCategory.key(e.shop) to e.category) else book.shops
        return book.copy(entries = book.entries.toMutableList().also { it[i] = e }, shops = learned)
    }

    fun remove(book: LifeBook, id: String): LifeBook = book.copy(entries = book.entries.filterNot { it.id == id })
}
