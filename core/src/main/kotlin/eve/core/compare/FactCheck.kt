package eve.core.compare

import eve.core.EveJson
import eve.core.life.LifeNumbers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 출처와 거기서 가져온 글(검색 발췌 + 읽은 본문). */
class SourceText(val source: Source, val text: String)

private val NUMBER = Regex("\\d+(?:[.,]\\d+)*")
private fun numbers(s: String) = NUMBER.findAll(s).map { it.value.replace(",", "") }.toSet()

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
    /** 앞에 이게 붙으면 더 긴 숫자의 일부이거나 다달이 내는 돈이다. "1월"은 날짜라 괜찮다. */
    private val NOT_A_PRICE = Regex("(?:[\\d.,]|(?<!\\d)월\\s?)$")
    private val OUT_OF_TEN = Regex("^\\s*(?:/\\s*10(?!\\d)|점?\\s*\\(?10점)")
    private val OF_TEN = Regex("10점\\s*만점(?:에|에서|\\s*기준|\\s*중)?\\s*$")

    /** 구절이 들어 있는 출처. [at]은 [text]에서 구절이 시작하는 곳. */
    private class Quoted(val n: Int, val text: String, val quote: String, val at: Int)

    /** JSON이 아니면 null. 맞는 값이 하나도 없으면 빈 [Side]. */
    fun side(name: String, json: String?, sources: List<SourceText>, criteria: List<String>, product: Boolean): Side? {
        val o = jsonIn(json) ?: return null
        val usable = sources.filter { about(name, it) }.associate { it.source.n to flat(it.text) }
        fun quoted(i: JsonObject): Quoted? {
            val n = i.textOf("source")?.toIntOrNull() ?: return null
            val text = usable[n] ?: return null
            val quote = i.textOf("quote")?.let(::flat) ?: return null
            return text.indexOf(quote).takeIf { it >= 0 }?.let { Quoted(n, text, quote, it) }
        }
        fun fact(i: JsonObject): Fact? {
            val q = quoted(i) ?: return null
            return i.textOf("text")?.let(::flat)?.takeIf { it.length <= MAX_LINE && numbersKnown(it, q.quote) }?.let { Fact(it, q.n) }
        }
        fun facts(k: String) = o.objects(k).mapNotNull(::fact).distinctBy { it.text }.take(MAX_LINES)
        return Side(
            name,
            prices = if (!product) emptyList() else o.objects("prices").mapNotNull { i -> quoted(i)?.let { price(i, it) } }.distinct(),
            rating = if (!product) null else o.objects("ratings").mapNotNull { i -> quoted(i)?.let { rating(i, it) } }.maxByOrNull { it.reviews ?: -1 },
            criteria = o.objects("criteria").mapNotNull { i -> i.textOf("label")?.takeIf { it in criteria }?.let { l -> fact(i)?.let { l to it } } }.toMap(),
            pros = facts("pros"),
            cons = facts("cons"),
        )
    }

    /** 이름의 낱말이 모두 나오는 글인지. 이름이 비슷한 다른 물건을 거른다. */
    private fun about(name: String, s: SourceText): Boolean {
        fun norm(t: String) = t.filterNot { it.isWhitespace() }.lowercase()
        val all = norm(s.source.title + s.text)
        return name.split(Regex("\\s+")).filter { it.length >= 2 }.ifEmpty { listOf(name) }.all { norm(it) in all }
    }

    private fun flat(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun price(i: JsonObject, q: Quoted): SitePrice? {
        val t = i.textOf("text")?.let(::flat) ?: return null
        if (!WON.containsMatchIn(t) || LifeNumbers.isForeign(t)) return null
        val won = LifeNumbers.won(t) ?: return null
        // 같은 글자가 여러 번 나오면 그중 하나라도 온전한 가격이면 된다.
        val real = Regex(Regex.escape(t)).findAll(q.quote).any { !NOT_A_PRICE.containsMatchIn(q.text.take(q.at + it.range.first)) }
        return if (real) SitePrice(won, q.n) else null
    }

    private fun rating(i: JsonObject, q: Quoted): Rating? {
        val t = i.textOf("stars") ?: return null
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
