package eve.core.compare

import kotlin.math.abs
import kotlin.math.roundToInt

/** 높은 쪽을 100으로 맞춘 가성비. */
data class ValueScores(val a: Int, val b: Int) {
    /** 어느 쪽이 낫다고 하기 어려운 차이인지. */
    val close: Boolean get() = abs(a - b) <= 10
}

/** 가성비 참고 점수. AI에 계산을 맡기지 않는다. */
object ValueScore {
    /** 리뷰가 이만큼 모여야 별점을 반쯤 믿는다. */
    private const val PRIOR_REVIEWS = 50
    private const val PRIOR_STARS = 4.0
    /** 별점은 대부분 4점대라 3점을 바닥으로 본다. */
    private const val FLOOR = 3.0

    /** 대표 가격. 최저가에는 액세서리나 중고가 섞이기 쉬워 가운데 값을 쓴다. */
    fun price(side: Side): SitePrice? = side.prices.sortedBy { it.won }.let { it.getOrNull((it.size - 1) / 2) }

    /** 어느 쪽이든 가격·별점·리뷰 수가 빠졌거나 둘 다 0점이면 null. */
    fun of(a: Side, b: Side): ValueScores? {
        val x = raw(a) ?: return null
        val y = raw(b) ?: return null
        val top = maxOf(x, y)
        if (top <= 0) return null
        return ValueScores((x / top * 100).roundToInt(), (y / top * 100).roundToInt())
    }

    private fun raw(s: Side): Double? {
        val won = price(s)?.won?.takeIf { it > 0 } ?: return null
        val r = s.rating ?: return null
        val n = r.reviews ?: return null
        val stars = (n * r.stars + PRIOR_REVIEWS * PRIOR_STARS) / (n + PRIOR_REVIEWS)
        return (stars - FLOOR).coerceAtLeast(0.0) / won
    }
}
