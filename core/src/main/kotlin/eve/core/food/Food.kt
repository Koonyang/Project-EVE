package eve.core.food

import eve.core.EveJson
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

/** 마르테스트로가 할인을 모으는 마트. [key]는 그쪽 파일의 이름표. [bundle]은 1+1처럼 여러 개 사야 그 값인 곳. */
enum class FoodMart(val key: String, val label: String, val bundle: Boolean = false) {
    TOPMART("topmart", "탑마트"), EMART24("emart24", "이마트24", true), EMART("emart", "이마트"), HOMEPLUS("homeplus", "홈플러스"),
    LOTTEMART("lottemart", "롯데마트"), COSTCO("costco", "코스트코"), CU("cu", "CU", true), SEVEN("seven", "세븐일레븐", true);

    companion object { val DEFAULT = setOf(TOPMART, EMART24) }
}

/** 메뉴 하나. 마트 한 곳의 할인만 본다. [cost]는 주재료 값을 다 알 때만 있다. */
@Serializable
data class Menu(
    val name: String, val cat: String = "", val score: Double = 0.0, val cost: Int? = null, val est: Boolean = false,
    /** 재료 할인 중 가장 먼저 끝나는 날. */
    val until: String? = null,
    val easy: Boolean = false,
    /** 할인 중인 주재료와 따로 사야 하는 주재료. */
    val sale: List<String> = emptyList(), val miss: List<String> = emptyList(),
    /** "재료, 재료 / 만드는 법". 못 먹는 것을 거를 때 만드는 법의 양념까지 본다. */
    val parts: String = "",
) {
    val side: Boolean get() = cat == "반찬"
}

@Serializable
data class MartMenus(val name: String = "", val menus: List<Menu> = emptyList())

/** 마르테스트로의 data/ville.json. 그쪽 `scripts/build_ville.js`가 만든다. */
@Serializable
data class FoodData(val version: Int, val updated: String? = null, val marts: Map<String, MartMenus>) {
    companion object {
        /** 모르는 모양이면 null. */
        fun parse(json: String): FoodData? = runCatching { EveJson.decodeFromString(serializer(), json) }.getOrNull()?.takeIf { it.version == 1 }
    }
}

/** 공개된 파일 하나를 받기만 한다. 사용자에 대한 것은 아무것도 보내지 않는다. */
class Martestro(private val http: OkHttpClient, private val url: String = SITE + "data/ville.json") {
    /** 못 가져오면 null. */
    suspend fun load(): FoodData? = withContext(Dispatchers.IO) {
        runCatching { http.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) FoodData.parse(r.body!!.string()) else null } }.getOrNull()
    }

    companion object { const val SITE = "https://koonyang.github.io/martestro/" }
}

/** 바라는 것. [avoid]는 하나라도 들어가면 빼고, [want]는 하나라도 들어가야 고른다. */
data class FoodAsk(val avoid: List<String> = emptyList(), val want: List<String> = emptyList(), val cheap: Boolean = false, val easy: Boolean = false)

data class Pick(val mart: FoodMart, val menu: Menu)

/** 추천한 메뉴와 날짜. 같은 것을 날마다 권하지 않으려고 둔다. */
object FoodRecent {
    private const val DAYS = 7L

    fun decode(s: String?, today: LocalDate): Map<String, LocalDate> = s.orEmpty().lines().mapNotNull { l ->
        val day = runCatching { LocalDate.parse(l.substringBefore('|')) }.getOrNull() ?: return@mapNotNull null
        (l.substringAfter('|') to day).takeIf { day > today.minusDays(DAYS) }
    }.toMap()

    fun add(s: String?, names: List<String>, today: LocalDate): String =
        (decode(s, today) + names.associateWith { today }).entries.joinToString("\n") { "${it.value}|${it.key}" }
}

object FoodPick {
    const val COUNT = 3

    fun pick(data: FoodData, marts: Set<FoodMart>, ask: FoodAsk, recent: Set<String>, today: LocalDate): List<Pick> {
        fun squash(s: String) = s.replace(" ", "")
        fun has(text: String, words: List<String>) = squash(text).let { all -> words.any { squash(it) in all } }
        // 뺄 것은 만드는 법까지 보고, 바라는 것은 재료까지만 본다("탕"이 "설탕"에 걸리지 않게).
        fun unwanted(m: Menu) = has("${m.name} ${m.parts}", ask.avoid)
        fun wanted(m: Menu) = ask.want.isEmpty() || has("${m.name} ${m.cat} ${m.parts.substringBefore(" / ")}", ask.want)
        val order = compareBy<Pick> { it.menu.name in recent }
            .then(if (ask.cheap) compareBy<Pick> { it.menu.side }.thenBy(nullsLast()) { it.menu.cost } else compareBy { 0 })
            .thenByDescending { it.menu.score }
        val all = marts.sorted().flatMap { mart -> data.marts[mart.key]?.menus.orEmpty().map { Pick(mart, it) } }
            .filter { (_, m) -> (m.until == null || m.until >= today.toString()) && !unwanted(m) && wanted(m) && (!ask.easy || m.easy) }
            .sortedWith(order)
        val out = mutableListOf<Pick>()
        fun take(from: List<Pick>, max: Int) = from.forEach { p -> if (out.size < max && out.none { it.menu.name == p.menu.name }) out += p }
        // 고른 마트마다 하나씩은 보여 주고, 나머지는 주재료가 겹치지 않는 것부터 채운다. 싼 것을 물으면 끼니부터 값 순서로만 본다.
        if (!ask.cheap) for (first in all.distinctBy { it.mart }) take(all.filter { it.mart == first.mart }, minOf(out.size + 1, COUNT))
        if (!ask.cheap) all.forEach { p -> if (out.none { it.menu.sale.firstOrNull() == p.menu.sale.firstOrNull() }) take(listOf(p), COUNT) }
        take(all, COUNT)
        return out.sortedWith(order)
    }
}

/** 추천 글. 값과 할인은 받은 그대로만 쓴다. */
object FoodText {
    const val FAILED = "오류: 마르테스트로에서 할인 정보를 못 가져옴. 메뉴나 가격을 지어내지 말고 잠시 뒤 다시 물어 달라고 할 것"
    const val NO_MART = "고른 마트가 없음. 설정 → 오늘 뭐 먹지에서 장 보는 마트를 고르라고 안내할 것"
    const val TITLE = "오늘 할인으로 고른 메뉴"
    private const val OLD_DAYS = 2L
    private const val MAX_NAMES = 4

    fun write(data: FoodData, marts: Set<FoodMart>, picks: List<Pick>, today: LocalDate): String {
        val none = marts.sorted().filter { m -> data.marts[m.key]?.menus.orEmpty().none { it.until == null || it.until >= today.toString() } }
        val notes = listOfNotNull(
            picks.filter { it.mart.bundle && it.menu.cost != null }.map { it.mart.label }.distinct().ifEmpty { null }?.let { "${it.joinToString(", ")} 가격은 1+1 같은 행사대로 여러 개 샀을 때 기준" },
            if (picks.any { it.menu.cost == null }) "가격이 없는 메뉴는 전단만으로 한 끼 값을 알 수 없음" else null,
            none.ifEmpty { null }?.let { "${it.joinToString(", ") { m -> m.label }}: 지금 할인 정보 없음" },
            data.updated?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate() }.getOrNull() }
                ?.takeIf { ChronoUnit.DAYS.between(it, today) > OLD_DAYS }?.let { "할인 정보가 ${it.monthValue}월 ${it.dayOfMonth}일 것이라 지금과 다를 수 있음" },
        ).map { "참고: $it" }
        val head = if (picks.isEmpty()) listOf(if (none.size == marts.size) "할인 정보가 없어서 고를 메뉴가 없음" else "조건에 맞는 메뉴가 없음") else listOf(TITLE) + picks.map(::line)
        return (head + notes).joinToString("\n")
    }

    private fun some(l: List<String>) = l.take(MAX_NAMES).joinToString(", ") + if (l.size > MAX_NAMES) " 외 ${l.size - MAX_NAMES}개" else ""

    private fun line(p: Pick): String = listOfNotNull(
        p.menu.name + if (p.menu.side) "(반찬)" else "",
        p.menu.cost?.let { "주재료값 한 끼 약 ${"%,d".format(it)}원" + if (p.menu.est) "(추정)" else "" },
        "${p.mart.label} ${some(p.menu.sale)} 할인",
        p.menu.miss.ifEmpty { null }?.let { "따로 살 것 ${some(it)}" },
    ).joinToString(" · ")
}
