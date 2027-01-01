package eve.core.compare

import eve.core.EveJson
import kotlinx.serialization.Serializable

/** 값이 나온 웹페이지. [n]은 레포트에 `[1]`처럼 적는 번호. */
@Serializable data class Source(val n: Int, val title: String, val url: String, val published: String? = null)

/** 출처가 달린 한 줄. */
@Serializable data class Fact(val text: String, val source: Int)

@Serializable data class SitePrice(val won: Long, val source: Int)

/** 5점 만점 별점. [reviews]는 같은 출처에서 확인한 리뷰 수. */
@Serializable data class Rating(val stars: Double, val reviews: Long?, val source: Int)

/** 비교 대상 하나에서 확인된 값. 없는 것은 비워 둔다. */
@Serializable
data class Side(
    val name: String,
    val prices: List<SitePrice> = emptyList(),
    val rating: Rating? = null,
    /** 사용자가 말한 기준 → 내용. */
    val criteria: Map<String, Fact> = emptyMap(),
    val pros: List<Fact> = emptyList(),
    val cons: List<Fact> = emptyList(),
) {
    /** 확인된 값이 하나도 없는지. */
    val empty: Boolean get() = prices.isEmpty() && rating == null && criteria.isEmpty() && pros.isEmpty() && cons.isEmpty()
}

/** 표 아래 문단. */
@Serializable data class Section(val title: String, val text: String, val sources: List<Int> = emptyList())

@Serializable
data class CompareReport(
    val id: String,
    val createdAt: Long,
    /** 물건이면 true. 요금제·여행지처럼 가격표와 별점이 없는 것이면 false. */
    val product: Boolean,
    val focus: List<String>,
    val a: Side,
    val b: Side,
    val sources: List<Source>,
    val conclusion: String,
    /** 검색 일부가 실패해 찾은 것만으로 만들었는지. */
    val partial: Boolean,
    val sections: List<Section> = emptyList(),
)

/** 저장한 레포트. 새것이 앞이다. */
@Serializable
data class ReportBook(val reports: List<CompareReport> = emptyList()) {
    fun add(r: CompareReport) = ReportBook((listOf(r) + reports.filter { it.id != r.id }).take(MAX))
    fun remove(id: String) = ReportBook(reports.filter { it.id != id })
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        private const val MAX = 50
        /** 깨진 글이면 던진다. */
        fun decode(json: String): ReportBook = EveJson.decodeFromString(serializer(), json)
    }
}
