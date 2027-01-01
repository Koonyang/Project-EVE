package eve.core.compare

import eve.core.life.LifeText
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 표의 한 칸. [sources]는 출처 번호. */
data class CompareCell(val text: String, val sources: List<Int> = emptyList()) {
    /** "29,900원 [1][3]" */
    val marked: String get() = text + CompareText.marks(sources)
}

data class CompareRow(val label: String, val a: CompareCell, val b: CompareCell)

data class ShopPrice(val site: String, val price: String, val source: Int)

enum class Ahead { A, B }

/** 맞대결 막대의 한쪽. [fill]은 막대 길이(0~1). */
data class MeterCell(val text: String, val sub: String?, val fill: Float, val sources: List<Int> = emptyList())

/** 숫자로 견줄 수 있는 줄. [ahead]는 나은 쪽, 어느 쪽이라고 하기 어려우면 null. */
data class CompareMeter(val label: String, val a: MeterCell?, val b: MeterCell?, val ahead: Ahead?, val note: String? = null)

/** 레포트에 적는 글. 화면과 쓰기 프롬프트가 같은 글을 쓴다. */
object CompareText {
    const val UNKNOWN = "확인 못 함"
    const val PRICE_NOTE = "웹에서 찾은 가격이라 지금 값과 다를 수 있어요."

    fun title(r: CompareReport) = "${r.a.name} vs ${r.b.name}"

    fun marks(sources: List<Int>) = if (sources.isEmpty()) "" else sources.joinToString("", " ") { "[$it]" }

    fun rows(r: CompareReport): List<CompareRow> = buildList {
        fun row(label: String, cell: (Side) -> CompareCell?) = add(CompareRow(label, cell(r.a) ?: CompareCell(UNKNOWN), cell(r.b) ?: CompareCell(UNKNOWN)))
        if (r.product) {
            row("가격") { s -> ValueScore.price(s)?.let { CompareCell(won(it.won), listOf(it.source)) } }
            row("별점") { s -> s.rating?.let { CompareCell(stars(it), listOf(it.source)) } }
            ValueScore.of(r.a, r.b)?.let { v ->
                val close = if (v.close) " · 비슷함" else ""
                add(CompareRow("가성비", CompareCell("${v.a}점$close"), CompareCell("${v.b}점$close")))
            }
        }
        r.focus.forEach { f -> row(f) { s -> s.criteria[f]?.let { lines(listOf(it)) } } }
        row("장점") { lines(it.pros) }
        row("단점") { lines(it.cons) }
    }

    /** 이만큼은 모여야 별점이 높다고 나은 쪽으로 친다. */
    private const val ENOUGH_REVIEWS = 50

    fun meters(r: CompareReport): List<CompareMeter> = if (!r.product) emptyList() else buildList {
        val (pa, pb) = ValueScore.price(r.a) to ValueScore.price(r.b)
        val top = maxOf(pa?.won ?: 0, pb?.won ?: 0, 1).toFloat()
        fun price(p: SitePrice?) = p?.let { MeterCell(won(it.won), null, it.won / top, listOf(it.source)) }
        add(CompareMeter("가격", price(pa), price(pb), if (pa == null || pb == null) null else ahead(pb.won.compareTo(pa.won))))

        val (ra, rb) = r.a.rating to r.b.rating
        fun stars(x: Rating?) = x?.let { MeterCell(it.stars.toString(), reviews(it), (it.stars / 5).toFloat(), listOf(it.source)) }
        val sure = listOf(ra, rb).all { (it?.reviews ?: 0) >= ENOUGH_REVIEWS }
        add(CompareMeter("별점", stars(ra), stars(rb), if (ra != null && rb != null && sure) ahead(ra.stars.compareTo(rb.stars)) else null))

        ValueScore.of(r.a, r.b)?.let { v ->
            fun score(n: Int) = MeterCell("${n}점", null, n / 100f)
            add(CompareMeter("가성비", score(v.a), score(v.b), if (v.close) null else ahead(v.a.compareTo(v.b)), if (v.close) "비슷함" else null))
        }
    }

    private fun ahead(c: Int) = if (c > 0) Ahead.A else if (c < 0) Ahead.B else null

    /** 가게별 가격, 싼 순서. */
    fun sitePrices(r: CompareReport, side: Side): List<ShopPrice> = side.prices.sortedBy { it.won }.map { p ->
        ShopPrice(r.sources.find { it.n == p.source }?.let(::site).orEmpty(), won(p.won), p.source)
    }

    fun site(s: Source): String = s.url.toHttpUrlOrNull()?.host?.removePrefix("www.").orEmpty()

    /** 결론과 문단을 쓸 AI에 주는 표. */
    fun table(r: CompareReport): String = rows(r).joinToString("\n") { row ->
        fun cell(s: Side, c: CompareCell) = "${s.name}: ${c.marked.replace("\n", ", ")}"
        "${row.label}\n  ${cell(r.a, row.a)}\n  ${cell(r.b, row.b)}"
    }

    private fun won(v: Long) = LifeText.won(v.toDouble())
    private fun stars(r: Rating) = "${r.stars} (${reviews(r)})"
    private fun reviews(r: Rating) = r.reviews?.let { "리뷰 ${"%,d".format(Locale.ROOT, it)}개" } ?: "리뷰 수 모름"
    private fun lines(f: List<Fact>) = if (f.isEmpty()) null else CompareCell(f.joinToString("\n") { it.text }, f.map { it.source }.distinct())
}
