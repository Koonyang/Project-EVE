package eve.core.widget

import kotlin.math.abs

/**
 * 홈 화면이 위젯을 줄여 그린 비율. 삼성 홈처럼 줄여 그리는 곳에서는, 누른 위치(sourceBounds)의 왼쪽 위는 맞지만
 * 너비와 높이는 줄이기 전 값이 온다. 그대로 쓰면 얼굴이 크고 오른쪽 아래로 어긋난다.
 */
object WidgetScale {
    private const val NEAR_PX = 3f
    private const val SAME_SHAPE = 0.04f
    private val SANE = 0.4f..1.6f

    /** [seen]은 그 자리에서 실제로 보이는 네모들. 왼쪽 위와 모양이 같은 것이 위젯이다. 없으면 null. */
    fun of(tapped: Box, seen: List<Box>): Float? {
        if (tapped.width <= 0 || tapped.height <= 0) return null
        return seen.filter { abs(it.left - tapped.left) <= NEAR_PX && abs(it.top - tapped.top) <= NEAR_PX }
            .map { it.width / tapped.width to it.height / tapped.height }
            .filter { (w, h) -> w in SANE && abs(w - h) <= SAME_SHAPE }
            .minOfOrNull { (w, _) -> w }
    }
}
