package eve.core.life

import java.math.BigDecimal
import java.math.RoundingMode

/** 말한 금액과 양을 숫자로 읽는다. AI가 옮기다 자릿수를 틀리지 않게 앱이 직접 읽고, 애매하면 null. */
object LifeNumbers {
    private val DIGITS = mapOf('영' to 0, '공' to 0, '일' to 1, '이' to 2, '삼' to 3, '사' to 4, '오' to 5, '육' to 6, '칠' to 7, '팔' to 8, '구' to 9)
    private val SMALL = mapOf('십' to 10, '백' to 100, '천' to 1000)
    private val BIG = mapOf('만' to 10_000L, '억' to 100_000_000L)
    private val SPLIT_DIGITS = Regex("\\d\\s+\\d")
    private val PLAIN = Regex("\\d{1,3}(,\\d{3})+(\\.\\d+)?|\\d+(\\.\\d+)?")

    /** "9천", "만 이천", "3만5천", "1.5만", "12,000", "칠십". */
    fun parse(text: String): BigDecimal? {
        if (SPLIT_DIGITS.containsMatchIn(text)) return null // "3 4천"을 34천으로 붙여 읽지 않게
        val s = text.filterNot { it.isWhitespace() }
        if (s.isEmpty()) return null
        if (PLAIN.matches(s)) return BigDecimal(s.replace(",", ""))
        var total = BigDecimal.ZERO
        var part = BigDecimal.ZERO   // 만·억 앞의 묶음
        var n: BigDecimal? = null    // 아직 자리가 안 정해진 숫자
        var lastSmall = Long.MAX_VALUE
        var lastBig = Long.MAX_VALUE
        var sawUnit = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val num = PLAIN.matchAt(s, i)
            when {
                num != null -> { if (n != null) return null; n = BigDecimal(num.value.replace(",", "")); i = num.range.last + 1; continue }
                c in DIGITS -> { if (n != null) return null; n = BigDecimal(DIGITS.getValue(c)) }
                c in SMALL -> {
                    val u = SMALL.getValue(c).toLong()
                    if (u >= lastSmall) return null
                    part += (n ?: BigDecimal.ONE) * BigDecimal(u)
                    n = null; lastSmall = u; sawUnit = true
                }
                c in BIG -> {
                    val u = BIG.getValue(c)
                    if (u >= lastBig) return null
                    val head = part + (n ?: BigDecimal.ZERO)
                    total += (if (head.signum() == 0) BigDecimal.ONE else head) * BigDecimal(u)
                    part = BigDecimal.ZERO; n = null; lastSmall = Long.MAX_VALUE; lastBig = u; sawUnit = true
                }
                else -> return null
            }
            i++
        }
        // "3만5"는 3만 5천인지 3만 5원인지 알 수 없다. "3만 500"이나 "이십오"는 분명하다.
        val rest = n
        if (rest != null && sawUnit) {
            if (rest >= BigDecimal(minOf(lastSmall, lastBig))) return null
            if (rest < BigDecimal.TEN && lastSmall != 10L) return null
        }
        return total + part + (rest ?: BigDecimal.ZERO)
    }

    /** 원 단위 금액. 외화·소수·0은 받지 않는다. */
    fun won(text: String): Long? {
        val s = text.trim().removePrefix("₩").removeSuffix("원").removeSuffix("KRW").trim()
        val v = parse(s) ?: return null
        return runCatching { v.longValueExact() }.getOrNull()?.takeIf { it > 0 }
    }

    fun isForeign(text: String) = Regex("달러|불$|엔$|유로|위안|파운드|[$€¥£]|USD|JPY|EUR", RegexOption.IGNORE_CASE).containsMatchIn(text.trim())
}

/** 측정값 단위. 같은 이름끼리 더하고 견줄 수 있게 기준 단위로 맞춘다. */
object LifeUnits {
    private val NAMES = mapOf("체중" to "몸무게", "무게" to "몸무게", "러닝" to "달리기", "조깅" to "달리기", "뛰기" to "달리기", "산책" to "걷기", "수면시간" to "수면", "잠" to "수면")
    private val DISTANCE = setOf("달리기", "걷기", "자전거", "수영", "등산")

    private class Def(val base: String, val factor: BigDecimal)
    private fun def(base: String, factor: String = "1") = Def(base, BigDecimal(factor))
    private val UNITS = mapOf(
        "kg" to def("kg"), "킬로그램" to def("kg"), "g" to def("kg", "0.001"), "그램" to def("kg", "0.001"),
        "km" to def("km"), "킬로미터" to def("km"), "m" to def("km", "0.001"), "미터" to def("km", "0.001"),
        "분" to def("분"), "시간" to def("분", "60"),
        "보" to def("보"), "걸음" to def("보"), "회" to def("회"), "번" to def("회"), "개" to def("개"), "잔" to def("잔"),
        "cm" to def("cm"), "센티" to def("cm"), "센티미터" to def("cm"), "%" to def("%"), "퍼센트" to def("%"), "프로" to def("%"),
        "ml" to def("ml"), "밀리리터" to def("ml"), "l" to def("ml", "1000"), "리터" to def("ml", "1000"),
        "도" to def("도"), "℃" to def("도"), "kcal" to def("kcal"), "칼로리" to def("kcal"),
    )
    /** 더하는 게 뜻있는 단위. 몸무게·체온 같은 것은 처음과 마지막을 견준다. */
    private val SUMMED = setOf("km", "분", "보", "회", "개", "잔", "ml", "kcal")
    private val HOURS = Regex("(.+?)시간(?:(반)|(.+?)분)?")

    fun name(raw: String): String = raw.trim().let { NAMES[it.replace(" ", "")] ?: it }
    fun summed(unit: String) = unit in SUMMED

    /** 숫자와 기준 단위. 단위를 안 말했으면 몸무게만 kg로 보고 나머지는 빈 단위. */
    fun read(name: String, text: String): Pair<Double, String>? {
        val s = text.filterNot { it.isWhitespace() }.lowercase()
        HOURS.matchEntire(s)?.let { m ->
            val h = LifeNumbers.parse(m.groupValues[1]) ?: HOUR_WORDS[m.groupValues[1]] ?: return null
            val min = when {
                m.groupValues[2].isNotEmpty() -> BigDecimal(30)
                m.groupValues[3].isNotEmpty() -> LifeNumbers.parse(m.groupValues[3]) ?: return null
                else -> BigDecimal.ZERO
            }
            return round(h * BigDecimal(60) + min) to "분"
        }
        if (s.endsWith("킬로") || s.endsWith("키로")) {
            val v = LifeNumbers.parse(s.dropLast(2)) ?: return null
            return round(v) to if (name in DISTANCE) "km" else "kg"
        }
        val unit = UNITS.keys.filter { s.endsWith(it) }.maxByOrNull { it.length }
        val v = LifeNumbers.parse(if (unit == null) s else s.removeSuffix(unit)) ?: return null
        val d = unit?.let(UNITS::getValue) ?: return round(v) to if (name == "몸무게") "kg" else ""
        return round(v * d.factor) to d.base
    }

    private val HOUR_WORDS = listOf("한", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉", "열")
        .mapIndexed { i, w -> w to BigDecimal(i + 1) }.toMap()

    private fun round(v: BigDecimal) = v.setScale(3, RoundingMode.HALF_UP).toDouble()
}
