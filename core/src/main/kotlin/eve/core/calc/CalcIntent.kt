package eve.core.calc

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

private val splitRe = Regex("^(\\d+)\\s*(\\d+)\\s*명(이서|이|에서)?\\s*(나누|엔빵|n빵|더치)")
private val discountRe = Regex("^(\\d+)\\s*(\\d+(?:\\.\\d+)?)\\s*%\\s*할인")
private val percentOfRe = Regex("^(\\d+)\\s*(의|에서)\\s*(\\d+(?:\\.\\d+)?)\\s*%")
private val tailRe = Regex("\\s*(은|는)?\\s*(얼마|몇)?\\s*(야|예요|에요|지|이야)?\\s*\\??\\s*$")
private val exprRe = Regex("^[0-9+\\-*/×÷x().%^ ]+$")
private val opRe = Regex("\\d\\s*[+\\-*/×÷x^%]")

private val dashSlashRe = Regex("^\\d+([-/]\\d+)+$")

/** 전화번호·날짜처럼 보이면 true(계산으로 가로채지 않음). */
private fun looksLikeNumberOrDate(e: String): Boolean {
    if (!dashSlashRe.matches(e)) return false
    val groups = e.split('-', '/')
    if (groups.size >= 3) return true
    if (groups.any { it.length >= 2 && it.startsWith("0") }) return true
    val a = groups[0].toInt(); val b = groups[1].toInt()
    return '/' in e && a in 1..12 && b in 1..31
}

/** 계산 요청이면 AI 없이 답 문장을, 아니면 null(AI로 넘김). */
fun matchCalc(utterance: String): String? {
    val s = Calc.normalizeKoreanNumbers(utterance.trim())
    if (s.isEmpty()) return null
    splitRe.find(s)?.let { m ->
        val n = BigDecimal(m.groupValues[2])
        if (n.signum() == 0) return null
        val each = BigDecimal(m.groupValues[1]).divide(n, 0, RoundingMode.CEILING)
        return "한 명당 ${Calc.format(each)}원이에요."
    }
    discountRe.find(s)?.let { m ->
        val v = BigDecimal(m.groupValues[1]) * (BigDecimal(100) - BigDecimal(m.groupValues[2])) / BigDecimal(100)
        return "할인하면 ${Calc.format(v)}원이에요."
    }
    percentOfRe.find(s)?.let { m ->
        val v = BigDecimal(m.groupValues[1]).multiply(BigDecimal(m.groupValues[3])).divide(BigDecimal(100), MathContext.DECIMAL128)
        return "${Calc.format(v)} 나와요."
    }
    val e = tailRe.replace(s, "")
    if (!exprRe.matches(e) || !opRe.containsMatchIn(e) || looksLikeNumberOrDate(e.replace(" ", ""))) return null
    return Calc.eval(e)?.let { "${Calc.format(it)} 나와요." }
}
