package eve.core.widget

import kotlin.math.abs

/** 화면 위의 네모(px). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
}

/** 빌레의 둥근 몸(px). */
data class Ball(val x: Float, val y: Float, val r: Float)

/**
 * 늘어난 바의 한순간. 머리([head])는 늘 동그랗고 꼬리([tail])가 떡처럼 끌려 나간다.
 * [neck]은 가운데의 반폭: 몸보다 작으면 허리가 잘록하고, 같으면 곧은 바다.
 */
data class StretchShape(val head: Ball, val tail: Ball, val neck: Float)

/** 1x1 위젯의 빌레가 4x1 바로 늘어나는 모양. 진행([shapeAt]의 p)은 0이 위젯 속 얼굴과 똑같은 공, 1이 바. */
class StretchBar private constructor(private val from: Ball, private val head: Ball, private val tail: Ball) {
    /** 다 늘어났을 때의 자리. */
    val box = Box(minOf(head.x, tail.x) - head.r, head.y - head.r, maxOf(head.x, tail.x) + head.r, head.y + head.r)
    /** 얼굴이 오른쪽 끝에 있는지(위젯이 화면 오른쪽에 있을 때). */
    val faceOnRight = tail.x < head.x

    /**
     * [velocity]는 p가 1초에 변하는 양. 빠를수록 허리가 가늘어진다.
     * [swell]은 작은 공이 바의 굵기까지 커진 정도(0~1). 닫을 때는 -1까지 가며 아주 사라진다.
     */
    fun shapeAt(p: Float, velocity: Float, swell: Float = 0f): StretchShape {
        val t = when {
            p < 0 -> 0f
            p > 1 -> 1 + (p - 1) * OVERSHOOT // 화면 밖으로 튀어 나가지 않게 덜 출렁인다
            else -> p
        }
        val h = mix(from, head, t.coerceAtMost(1f)).copy(r = mix(from.r, head.r, maxOf(swell, t).coerceIn(0f, 1f)) * (1 + swell.coerceIn(-1f, 0f)))
        // 아직 공 모양일 때 가늘어지면 작아지는 것처럼 보인다.
        val pinch = (abs(velocity) * PINCH_PER_SPEED).coerceAtMost(MAX_PINCH) * (t / PINCH_FROM).coerceAtMost(1f)
        val end = mix(from, tail, t)
        return StretchShape(h, Ball(end.x, h.y, h.r * (1 - pinch * 0.4f)), h.r * (1 - pinch))
    }

    /**
     * 몸 [s] 안의 검은 화면. 처음엔 얼굴의 기울어진 바이저이고, 늘어나면 몸을 테두리만 남기고 채운다.
     * [more]는 위아래로 늘어난 높이, [waist]는 그때 옆구리가 들어가는 폭.
     */
    fun screenAt(s: StretchShape, p: Float, more: Float, down: Boolean, waist: Float): FaceScreen {
        val t = p.coerceIn(0f, 1f)
        val u = s.head.r / BALL
        fun edge(face: Float) = mix(face, RIM, t) * u
        val box = Box(
            minOf(s.head.x - s.head.r, s.tail.x - s.tail.r) + edge(BALL + VISOR_X - FaceScreen.HALF_W),
            s.head.y - s.head.r + edge(BALL + VISOR_Y - FaceScreen.HALF_H) - if (down) 0f else more,
            maxOf(s.head.x + s.head.r, s.tail.x + s.tail.r) - edge(BALL - VISOR_X - FaceScreen.HALF_W),
            s.head.y + s.head.r - edge(BALL - VISOR_Y - FaceScreen.HALF_H) + if (down) more else 0f,
        )
        return FaceScreen(box, (box.height - more) / 2, VISOR_TILT * (1 - t / UPRIGHT_AT).coerceAtLeast(0f), waist, s)
    }

    /** 4x2로 늘어날 쪽: 아래에 [need]만큼 자리가 있으면 아래, 없으면 넓은 쪽. */
    fun opensDown(safe: Box, need: Float): Boolean = (safe.bottom - box.bottom).let { it >= need || it >= box.top - safe.top }

    /** 4x2로 더 늘어날 수 있는 가장 큰 높이. */
    fun room(safe: Box, down: Boolean, dp: Float): Float = (if (down) safe.bottom - box.bottom else box.top - safe.top) - MARGIN * dp

    companion object {
        /** 위아래로 늘어나는 동안 옆구리가 들어가는 폭(px). [more]는 늘어난 높이, [velocity]는 그게 1초에 변하는 양. */
        fun waist(more: Float, velocity: Float, dp: Float): Float = (abs(velocity) * 0.012f).coerceAtMost(minOf(MAX_WAIST * dp, more / 5))

        /** 얼굴 그림의 치수(구체 반지름 70). 바이저의 가운데와 기울기. */
        private const val BALL = 70f
        private const val VISOR_X = 7f
        private const val VISOR_Y = -7f
        private const val VISOR_TILT = -9f
        /** 다 늘어났을 때 화면 둘레에 남는 하얀 테두리. */
        private const val RIM = 11f
        /** 화면이 똑바로 서는 때. */
        private const val UPRIGHT_AT = 0.5f
        private const val PINCH_FROM = 0.3f
        /** 위젯 그림 속 얼굴의 반지름(dp). tools/face/satellite.py의 FACE에서 나온다. 같아야 얼굴이 둘로 보이지 않는다. */
        private const val WIDGET_R = 15.9f
        private const val MAX_WAIST = 12f
        private const val OVERSHOOT = 0.3f
        private const val PINCH_PER_SPEED = 0.07f
        private const val MAX_PINCH = 0.55f
        private const val MARGIN = 14f
        private const val HEIGHT = 56f
        private const val MIN_WIDTH = 280f
        private const val MAX_WIDTH = 420f

        /** [cell]은 위젯 한 칸, [safe]는 상태줄 등을 뺀 화면. [dp]는 1dp의 px. */
        fun of(cell: Box, safe: Box, dp: Float): StretchBar {
            val margin = MARGIN * dp
            val r = HEIGHT * dp / 2
            val ball = Ball(cell.centerX, (cell.top + cell.bottom) / 2, WIDGET_R * dp)
            // 가운데에 놓아도 위성 자리를 덮을 만큼.
            val reach = 2 * (abs(ball.x - safe.centerX) + r)
            val width = maxOf(cell.width * 4, reach).coerceIn(MIN_WIDTH * dp, MAX_WIDTH * dp).coerceAtMost(safe.width - 2 * margin)
            val onRight = ball.x > safe.centerX + 1
            // 좌우 여백이 같게 화면 가운데에. 넓은 화면에서만 위성 쪽으로 치우친다.
            val left = (safe.centerX - width / 2).coerceIn(ball.x + r - width, ball.x - r).coerceIn(safe.left + margin, safe.right - margin - width)
            val y = ball.y.coerceIn(safe.top + r, maxOf(safe.top + r, safe.bottom - r))
            val near = Ball(left + r, y, r)
            val far = Ball(left + width - r, y, r)
            return if (onRight) StretchBar(ball, far, near) else StretchBar(ball, near, far)
        }

        /** 답을 다 보고 나서 저절로 줄어들기까지. 길수록 오래 둔다. */
        fun holdMs(text: String, max: Long = 12_000L): Long = (3_000L + text.length * 70L).coerceAtMost(max)

        private fun mix(a: Ball, b: Ball, t: Float) = Ball(mix(a.x, b.x, t), mix(a.y, b.y, t), mix(a.r, b.r, t))
        private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    }
}
