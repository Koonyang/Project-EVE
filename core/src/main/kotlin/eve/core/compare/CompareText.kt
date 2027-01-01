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

    /** 가게별 가격, 싼 순서. */
    fun sitePrices(r: CompareReport, side: Side): List<CompareCell> = side.prices.sortedBy { it.won }.map { p ->
        val site = r.sources.find { it.n == p.source }?.url?.toHttpUrlOrNull()?.host?.removePrefix("www.").orEmpty()
        CompareCell("$site ${won(p.won)}".trim(), listOf(p.source))
    }

    /** 결론과 문단을 쓸 AI에 주는 표. */
    fun table(r: CompareReport): String = rows(r).joinToString("\n") { row ->
        fun cell(s: Side, c: CompareCell) = "${s.name}: ${c.marked.replace("\n", ", ")}"
        "${row.label}\n  ${cell(r.a, row.a)}\n  ${cell(r.b, row.b)}"
    }

    private fun won(v: Long) = LifeText.won(v.toDouble())
    private fun stars(r: Rating) = r.stars.toString() + (r.reviews?.let { " (리뷰 ${"%,d".format(Locale.ROOT, it)}개)" } ?: " (리뷰 수 모름)")
    private fun lines(f: List<Fact>) = if (f.isEmpty()) null else CompareCell(f.joinToString("\n") { it.text }, f.map { it.source }.distinct())
}
