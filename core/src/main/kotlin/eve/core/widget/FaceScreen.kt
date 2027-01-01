package eve.core.widget

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 몸과 함께 늘어나는 검은 화면(px). [box]는 유리의 자리, [tilt]는 얼굴일 때의 기울기(도).
 * [corner]는 늘어나지 않는 귀퉁이의 크기, [waist]는 위아래로 늘어나는 동안 옆구리가 들어가는 폭.
 */
data class FaceScreen(val box: Box, val corner: Float, val tilt: Float, val waist: Float, private val body: StretchShape) {
    /**
     * 그림(가로 [COLS] × 세로 [ROWS] 칸)의 격자점이 놓일 자리를 [out]에 x, y 순서로 채운다.
     * 귀퉁이는 모양을 지키고 가운데만 늘어나며, 몸의 허리가 잘록해지면 같이 잘록해진다.
     */
    fun mesh(out: FloatArray) {
        val unit = corner / HALF_H
        // 가운데가 귀퉁이보다 좁으면 늘이는 대신 귀퉁이를 줄인다.
        val side = minOf(corner, box.width / 2)
        val (cx, cy) = box.centerX to (box.top + box.bottom) / 2
        val rad = Math.toRadians(tilt.toDouble())
        val (c, s) = cos(rad).toFloat() to sin(rad).toFloat()
        var i = 0
        for (row in 0..ROWS) {
            val v = row * CELL - HALF_H - PAD
            val y = when {
                v < -SOFT -> box.top + (v + HALF_H) * unit
                v > SOFT -> box.bottom + (v - HALF_H) * unit
                else -> cy + v / SOFT * (box.height / 2 - (HALF_H - SOFT) * unit)
            }
            val inner = ((y - box.top) / box.height).coerceIn(0f, 1f)
            val inset = waist * 4 * inner * (1 - inner)
            for (col in 0..COLS) {
                val u = col * CELL - HALF_W - PAD
                val flat = HALF_W - HALF_H
                val x = when {
                    u < -flat -> box.left + side + (u + flat) * side / HALF_H + inset
                    u > flat -> box.right - side + (u - flat) * side / HALF_H - inset
                    else -> cx + u / flat * (box.width / 2 - side - inset)
                }
                val py = body.head.y + (y - body.head.y) * body.thin(x)
                out[i++] = cx + (x - cx) * c - (py - cy) * s
                out[i++] = cy + (x - cx) * s + (py - cy) * c
            }
        }
    }

    companion object {
        /** tools/face/render.py의 바이저와 같은 치수. 구체 반지름이 70일 때다. */
        const val HALF_W = 51f
        const val HALF_H = 27f
        const val PAD = 12f
        /** 그림에서 격자 한 칸. */
        const val CELL = 3f
        const val COLS = 42
        const val ROWS = 26
        /** 위아래로 늘어날 때 이 안쪽이 나눠 늘어난다. 거의 곧은 부분이라 귀퉁이가 찌그러지지 않는다. */
        private const val SOFT = 6f
        const val POINTS = (COLS + 1) * (ROWS + 1) * 2

        /** 그 자리의 몸이 머리보다 얼마나 가는지(1이면 같다). */
        private fun StretchShape.thin(x: Float): Float {
            val length = tail.x - head.x
            if (abs(length) < 1f) return 1f
            val t = ((x - head.x) / length).coerceIn(0f, 1f)
            val half = if (t < 0.5f) ease(head.r, neck, t * 2) else ease(neck, tail.r, t * 2 - 1)
            return half / head.r
        }

        private fun ease(a: Float, b: Float, t: Float) = a + (b - a) * t * t * (3 - 2 * t)
    }
}
