package eve.core.compare

import eve.core.EveJson
import eve.core.life.LifeNumbers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 출처와 거기서 가져온 글(검색 발췌 + 읽은 본문). */
class SourceText(val source: Source, val text: String)

private val NUMBER = Regex("\\d+(?:[.,]\\d+)*")
private fun numbers(s: String) = NUMBER.findAll(s).map { n ->
    n.value.replace(",", "").let { it.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: it } // 4와 4.0은 같은 숫자
}.toSet()

/** [text]의 숫자가 모두 [known]에도 온전한 숫자로 있는지. */
internal fun numbersKnown(text: String, known: String): Boolean = numbers(known).containsAll(numbers(text))

/** AI 답에서 JSON만 꺼낸다. 없거나 깨졌으면 null. */
internal fun jsonIn(reply: String?): JsonObject? {
    val from = reply?.indexOf('{') ?: return null
    val to = reply.lastIndexOf('}')
    if (from < 0 || to < from) return null
    return runCatching { EveJson.parseToJsonElement(reply.substring(from, to + 1)) as? JsonObject }.getOrNull()
}

internal fun JsonObject.textOf(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content?.trim()?.takeIf { it.isNotEmpty() }
internal fun JsonObject.objects(k: String): List<JsonObject> = (this[k] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

/** AI가 뽑은 값이 원문에 정말 있는지 확인하고, 있는 것만 남긴다. */
object FactCheck {
    private const val MAX_LINES = 5
    private const val MAX_LINE = 80
    private val WON = Regex("원|₩|KRW", RegexOption.IGNORE_CASE)
    /** 앞에 이게 붙으면 더 긴 금액의 일부이거나("2만 9,900원") 파는 값이 아니다. "1월"은 날짜라 괜찮다. */
    private val NOT_A_PRICE = Regex(
        "(?:[\\d.,]|\\d\\s?[만억천]\\s?|" +
            "(?:(?<!\\d)월|월납|할부금?|렌탈료?|구독료?|배송[비료]|쿠폰|적립금?|포인트|할인|최대)\\s*(?:최대|약)?\\s*[:\\-–]?\\s*)$",
    )
    /** 뒤에 이게 붙어도 파는 값이 아니다. "12개월 무이자"와 "배송비 무료"는 파는 값 뒤에도 붙으니 넣지 않는다. */
    private val NOT_A_PRICE_AFTER = Regex("^\\s*(?:/\\s*(?:월|개월)|씩|[x×*]\\s*\\d|할인(?!가)|적립)", RegexOption.IGNORE_CASE)
    /** 본품이 아닌 것. "충전 케이스"는 이어폰 본품 이름에 흔하다. */
    private val NOT_THE_ITEM = Regex("(?<!충전\\s?)케이스|필름|커버|이어팁|충전기|호환|거치대|스트랩|파우치|중고|리퍼")
    /** 이름 바로 뒤에 붙으면 다른 모델이다. */
    private val OTHER_MODEL = Regex("^(?:\\+|[\\s-]*(?:울트라|플러스|맥스|프로(?!모션|그램)|라이트|미니|엣지|(?:ultra|plus|max|pro|lite|mini|edge|fe)(?![a-z])))")
    private val OUT_OF_TEN = Regex("^\\s*점?\\s*(?:/\\s*10(?!\\d)|\\(?\\s*(?:만점\\s*)?10점)")
    private val OF_TEN = Regex("10점\\s*만점(?:에|에서|\\s*기준|\\s*중)?\\s*$")

    /** 구절이 들어 있는 출처. [at]은 [text]에서 구절이 시작하는 곳. */
    private class Quoted(val source: Source, val text: String, val quote: String, val at: Int) {
        val n get() = source.n
    }

    /** JSON이 아니면 null. 맞는 값이 하나도 없으면 빈 [Side]. */
    fun side(name: String, json: String?, sources: List<SourceText>, criteria: List<String>, product: Boolean): Side? {
        val o = jsonIn(json) ?: return null
        val usable = sources.filter { about(name, it) }.associateBy { it.source.n }
        fun quoted(i: JsonObject): Quoted? {
            val n = i.textOf("source")?.toIntOrNull() ?: return null
            val s = usable[n] ?: return null
            val text = flat(s.source.title + "\n" + s.text) // AI에게도 제목까지 보인다
            val quote = i.textOf("quote")?.let(::flat) ?: return null
            return text.indexOf(quote).takeIf { it >= 0 }?.let { Quoted(s.source, text, quote, it) }
        }
        fun fact(i: JsonObject): Fact? {
            val q = quoted(i) ?: return null
            return i.textOf("text")?.let(::flat)?.takeIf { it.length <= MAX_LINE && numbersKnown(it, q.quote) }?.let { Fact(it, q.n) }
        }
        fun facts(k: String) = o.objects(k).mapNotNull(::fact).distinctBy { it.text }.take(MAX_LINES)
        return Side(
            name,
            prices = if (!product) emptyList() else o.objects("prices").mapNotNull { i -> quoted(i)?.let { price(name, i, it) } }.distinct(),
            rating = if (!product) null else o.objects("ratings").mapNotNull { i -> quoted(i)?.takeIf { isItem(name, it.source.title + " " + it.quote) }?.let { rating(i, it) } }.maxByOrNull { it.reviews ?: -1 },
            criteria = o.objects("criteria").mapNotNull { i -> i.textOf("label")?.takeIf { it in criteria }?.let { l -> fact(i)?.let { l to it } } }.toMap(),
            pros = facts("pros"),
            cons = facts("cons"),
        )
    }

    /**
     * 이름이 가리키는 바로 그 모델의 글인지. 띄어쓰기와 붙임표는 가리지 않는다.
     * "버즈3"처럼 글자와 숫자가 섞인 모델명이 있으면 맨 앞 낱말(흔히 만든 곳)은 없어도 된다.
     */
    private fun about(name: String, s: SourceText): Boolean {
        val words = name.lowercase().split(Regex("\\s+")).map { w -> w.filter { it.isLetterOrDigit() || it == '+' }.replace(Regex("^(\\d+)세대$"), "$1") }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val model = words.drop(1).any { w -> w.any { it.isDigit() } && w.any { it.isLetter() } }
        // "프로 2"의 2는 혼자서는 아무 데나 있으니 앞 낱말에 붙여 찾는다.
        val joined = words.fold(listOf<String>()) { l, w -> if (l.isNotEmpty() && w.all { it.isDigit() }) l.dropLast(1) + (l.last() + w) else l + w }
        val keys = joined.map(::wordPattern)
        val title = s.source.title.lowercase()
        val all = title + "\n" + s.text.lowercase()
        if (!(if (model && keys.size > 1) keys.drop(1) else keys).all { it.containsMatchIn(all) }) return false
        val last = keys.last()
        val where = if (last.containsMatchIn(title)) title else all
        return last.findAll(where).any { !OTHER_MODEL.containsMatchIn(where.substring(it.range.last + 1)) }
    }

    /** 낱말을 찾는 규칙. 더 긴 숫자나 영어 낱말의 일부는 아니어야 한다. */
    private fun wordPattern(w: String): Regex {
        fun latin(c: Char) = c in 'a'..'z'
        val before = if (w.first().isDigit()) "(?<![\\d.,])" else if (latin(w.first())) "(?<![a-z])" else ""
        val after = if (w.last().isDigit()) "(?![a-z\\d]|[.,]\\d)" else if (latin(w.last())) "(?![a-z])" else ""
        return Regex(before + w.map { Regex.escape(it.toString()) }.joinToString("[\\s-]*") + after)
    }

    private fun isItem(name: String, around: String) = NOT_THE_ITEM.findAll(around).all { it.value in name }

    private fun flat(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun price(name: String, i: JsonObject, q: Quoted): SitePrice? {
        val t = i.textOf("text")?.let(::flat) ?: return null
        if (!WON.containsMatchIn(t) || LifeNumbers.isForeign(t)) return null
        val won = LifeNumbers.won(t.replace(Regex("^KRW\\s*(.+)$", RegexOption.IGNORE_CASE), "$1원")) ?: return null
        val spaced = Regex(t.filterNot { it.isWhitespace() }.map { Regex.escape(it.toString()) }.joinToString("\\s*"))
        // 같은 글자가 여러 번 나오면 그중 하나라도 온전한 가격이면 된다.
        val real = spaced.findAll(q.quote).any {
            val before = q.text.take(q.at + it.range.first)
            val near = before.takeLast(20).substringAfterLast("원") // 앞 물건의 설명은 보지 않는다
            !NOT_A_PRICE.containsMatchIn(before) && !NOT_A_PRICE_AFTER.containsMatchIn(q.text.substring(q.at + it.range.last + 1)) &&
                isItem(name, q.source.title + " | " + near)
        }
        return if (real) SitePrice(won, q.n) else null
    }

    private fun rating(i: JsonObject, q: Quoted): Rating? {
        val t = i.textOf("stars")?.substringBefore('/')?.trim()?.removeSuffix("점") ?: return null
        val stars = t.toDoubleOrNull()?.takeIf { it > 0 && it <= 5 } ?: return null
        val real = NUMBER.findAll(q.quote).any {
            it.value.toDoubleOrNull() == stars &&
                !OUT_OF_TEN.containsMatchIn(q.text.substring(q.at + it.range.last + 1)) &&
                !OF_TEN.containsMatchIn(q.text.take(q.at + it.range.first))
        }
        if (!real) return null
        val reviews = i.textOf("reviews")?.trimEnd('+', '개', '건')?.trim()?.takeIf { it in q.quote && numbersKnown(it, q.quote) }
            ?.let { LifeNumbers.parse(it) }?.toLong()?.takeIf { it > 0 }
        return Rating(stars, reviews, q.n)
    }
}
