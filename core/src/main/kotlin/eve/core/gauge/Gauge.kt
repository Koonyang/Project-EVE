package eve.core.gauge

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 빌레 안의 도구 화면. */
enum class GaugeKind(val wire: String, val label: String) { COMPASS("compass", "나침반"), LEVEL("level", "수평기"), COUNTER("counter", "계수기"), RULER("ruler", "자") }

enum class Direction(val label: String, val degrees: Int) {
    N("북쪽", 0), NE("북동쪽", 45), E("동쪽", 90), SE("남동쪽", 135), S("남쪽", 180), SW("남서쪽", 225), W("서쪽", 270), NW("북서쪽", 315);

    companion object {
        fun near(heading: Double): Direction = entries[(Compass.wrap(heading) / 45).roundToInt() % 8]

        /** "북", "북쪽", "북동" 모두. */
        fun of(text: String): Direction? = text.filterNot { it.isWhitespace() }.removeSuffix("쪽").removeSuffix("방향").removeSuffix("쪽")
            .let { t -> entries.firstOrNull { it.label == t + "쪽" } }
    }
}

object Compass {
    fun wrap(deg: Double): Double = (deg % 360 + 360) % 360

    /** [to]가 [from]에서 오른쪽으로 몇 도인지(-180~180). */
    fun turn(from: Double, to: Double): Double = wrap(to - from + 180) - 180

    /**
     * 회전 행렬(기기 → 동·북·위, 안드로이드 getRotationMatrix 모양)에서 보는 방위.
     * 눕혀 들면 폰 위쪽, 세워 들면 카메라가 보는 쪽.
     */
    fun heading(r: FloatArray): Double {
        val (east, north) = if (abs(r[8]) > 0.5f) r[1] to r[4] else -r[2] to -r[5]
        return wrap(Math.toDegrees(atan2(east.toDouble(), north.toDouble())))
    }

    /** 바늘이 떨리지 않게 359도와 1도 사이도 이어서 섞는다. */
    fun smooth(old: Double?, new: Double, part: Double = 0.2): Double = if (old == null) new else wrap(old + turn(old, new) * part)

    /** 여러 번 잰 값의 평균. */
    fun mean(headings: List<Double>): Double? {
        if (headings.isEmpty()) return null
        val x = headings.sumOf { cos(it * PI / 180) }; val y = headings.sumOf { sin(it * PI / 180) }
        return wrap(Math.toDegrees(atan2(y, x)))
    }

    fun answer(heading: Double, to: Direction, trueNorth: Boolean, sure: Boolean): String {
        val t = turn(heading, to.degrees.toDouble()).roundToInt()
        val where = when {
            abs(t) <= 10 -> "바로 앞이에요."
            abs(t) >= 170 -> "바로 뒤예요."
            else -> "${if (t > 0) "오른쪽" else "왼쪽"}으로 ${abs(t)}도예요."
        }
        return "${to.label}은 $where 지금은 ${Direction.near(heading).label}을 보고 있어요." +
            (if (trueNorth) "" else " 자석이 가리키는 북쪽 기준이에요.") +
            if (sure) "" else " 정확도가 낮아요. 폰을 8자로 흔들고 다시 해 보세요."
    }
}

/** 기울기. 눕혔으면 x·y 두 방향, 세웠으면 모서리 하나(y는 0). 도. [side]는 어느 모서리로 세웠는지(90도 단위). */
data class Tilt(val flat: Boolean, val x: Double, val y: Double, val side: Int = 0) {
    val most: Double get() = sqrt(x * x + y * y)
    val level: Boolean get() = most < LEVEL

    operator fun minus(o: Tilt?): Tilt = if (o == null || o.flat != flat || o.side != side) this else copy(x = x - o.x, y = y - o.y)

    companion object {
        const val LEVEL = 0.5

        /** 가속도(중력)에서. */
        fun of(ax: Double, ay: Double, az: Double): Tilt {
            val g = sqrt(ax * ax + ay * ay + az * az)
            if (g < 1) return Tilt(true, 0.0, 0.0)
            fun deg(v: Double) = Math.toDegrees(v)
            if (abs(az) > g * 0.7) return Tilt(true, deg(atan2(ax, abs(az))), deg(atan2(ay, abs(az))))
            val roll = deg(atan2(ax, ay))
            val side = (roll / 90).roundToInt()
            return Tilt(false, roll - side * 90, 0.0, side)
        }
    }
}

enum class CountOp(val wire: String) { ADD("add"), SET("set"), RESET("reset"), SHOW("show") }

object Counter {
    private const val MAX = 999_999
    fun next(now: Int, op: CountOp, amount: Int): Int = when (op) {
        CountOp.ADD -> (now.toLong() + amount).coerceIn(0, MAX.toLong()).toInt()
        CountOp.SET -> amount.coerceIn(0, MAX)
        CountOp.RESET -> 0
        CountOp.SHOW -> now
    }

    fun answer(n: Int): String = "계수기 $n${if (n.toString().last() in "2459") "예요" else "이에요"}."
}

/** 화면에 그리는 자. [dpi]는 폰이 말한 값이라 조금 틀릴 수 있어 [scale]로 고친다. */
class Ruler(dpi: Float, scale: Float) {
    val pxPerMm: Float = dpi / 25.4f * scale

    fun mm(px: Float): Float = px / pxPerMm

    companion object {
        /** 신용카드 긴 변(ISO/IEC 7810 ID-1). */
        const val CARD_MM = 85.6f
        val SCALES = 0.8f..1.25f
        fun text(mm: Float): String = "%.1fcm".format(mm / 10)
    }
}

object GaugeText {
    const val NO_SENSOR = "이 폰에는 방향 센서가 없어요."
    fun opened(k: GaugeKind) = "${k.label} 화면을 열었어요."
}
