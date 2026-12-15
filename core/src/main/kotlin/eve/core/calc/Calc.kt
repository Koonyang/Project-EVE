package eve.core.calc

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** AI가 암산하지 않도록 폰에서 하는 계산. 실패하면 null. */
object Calc {
    private const val SCALE = 10

    fun eval(expr: String): BigDecimal? {
        val s = expr.replace(" ", "")
        if (s.isEmpty()) return null
        return try {
            val p = Parser(s)
            val v = p.expr()
            if (p.pos != s.length) null else v
        } catch (e: ArithmeticException) {
            null
        } catch (e: IllegalStateException) {
            null
        }
    }

    fun format(v: BigDecimal): String {
        val r = v.setScale(SCALE, RoundingMode.HALF_UP).stripTrailingZeros()
        val df = DecimalFormat("#,##0.##########", DecimalFormatSymbols(Locale.US))
        df.roundingMode = RoundingMode.HALF_UP
        return df.format(r).let { if (it == "-0") "0" else it }
    }

    private val unitValue = mapOf('천' to BigDecimal(1_000), '만' to BigDecimal(10_000), '억' to BigDecimal(100_000_000), '조' to BigDecimal("1000000000000"))
    private val group = Regex("\\d+(?:\\.\\d+)?[천만억조](?:\\s*\\d+(?:\\.\\d+)?[천만억조])*(\\d+(?![\\d.]))?")
    private val part = Regex("(\\d+(?:\\.\\d+)?)([천만억조])")

    /** "3만 5천원" → "35000", "1,500원" → "1500". 그 밖의 글자는 그대로. */
    fun normalizeKoreanNumbers(s: String): String {
        var out = Regex("(?<=\\d),(?=\\d{3})").replace(s, "")
        out = group.replace(out) { m ->
            var sum = BigDecimal.ZERO
            part.findAll(m.value).forEach { sum += BigDecimal(it.groupValues[1]) * unitValue.getValue(it.groupValues[2][0]) }
            m.groups[1]?.let { sum += BigDecimal(it.value) }
            sum.stripTrailingZeros().toPlainString()
        }
        return Regex("(?<=\\d)원").replace(out, "")
    }

    private class Parser(val s: String) {
        var pos = 0
        private fun peek() = s.getOrNull(pos)
        private fun eat(c: Char): Boolean = if (peek() == c) { pos++; true } else false

        fun expr(): BigDecimal {
            var v = term()
            while (true) v = when {
                eat('+') -> v + term()
                eat('-') -> v - term()
                else -> return v
            }
        }

        private fun term(): BigDecimal {
            var v = power()
            while (true) v = when {
                eat('*') || eat('×') || eat('x') -> v * power()
                eat('/') || eat('÷') -> {
                    val d = power()
                    if (d.signum() == 0) throw ArithmeticException("0으로 나눔")
                    v.divide(d, MathContext.DECIMAL128)
                }
                else -> return v
            }
        }

        private fun power(): BigDecimal {
            val b = unary()
            if (!eat('^')) return b
            val e = power()
            val n = e.toInt()
            check(e.compareTo(BigDecimal(n)) == 0 && n in -999..999) { "지수 오류" }
            // 결과 자릿수가 너무 크면(메인 스레드 멈춤 방지) 계산하지 않는다.
            val digits = maxOf(1, b.precision() - b.scale()).toLong()
            check(b.abs() <= BigDecimal.ONE || digits * kotlin.math.abs(n) <= 1000) { "너무 큰 수" }
            return if (n >= 0) b.pow(n) else BigDecimal.ONE.divide(b.pow(-n), MathContext.DECIMAL128)
        }

        private fun unary(): BigDecimal = when {
            eat('-') -> unary().negate()
            eat('+') -> unary()
            else -> postfix()
        }

        private fun postfix(): BigDecimal {
            var v = atom()
            while (eat('%')) v = v.divide(BigDecimal(100))
            return v
        }

        private fun atom(): BigDecimal {
            if (eat('(')) {
                val v = expr()
                check(eat(')')) { "괄호" }
                return v
            }
            val start = pos
            while (peek()?.let { it.isDigit() || it == '.' } == true) pos++
            check(pos > start) { "숫자 없음" }
            return s.substring(start, pos).toBigDecimalOrNull() ?: error("숫자 형식")
        }
    }
}
