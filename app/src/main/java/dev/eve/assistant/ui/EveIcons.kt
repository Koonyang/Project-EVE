package dev.eve.assistant.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * 라이브러리 없이 직접 그린 선 아이콘. 색은 Icon의 tint로.
 * 그리는 규칙: 24칸, 선 1.8에 둥근 끝, 상자 모서리 반지름 2, 그림은 3~21칸 안, 좌우 대칭이면 가운데는 12.
 */
object EveIcons {
    private fun icon(name: String, vararg paths: String, fill: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = addPathNodes(paths.joinToString(" ")),
                fill = if (fill) SolidColor(Color.Black) else null,
                stroke = if (fill) null else SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    /** 모서리가 둥근 상자. */
    private fun box(l: Double, t: Double, r: Double, b: Double, c: Double = 2.0) =
        "M${l + c} ${t}H${r - c}A$c $c 0 0 1 $r ${t + c}V${b - c}A$c $c 0 0 1 ${r - c} ${b}H${l + c}A$c $c 0 0 1 $l ${b - c}V${t + c}A$c $c 0 0 1 ${l + c} ${t}Z"

    private fun circle(x: Double, y: Double, r: Double) = "M${x - r} ${y}A$r $r 0 1 1 ${x + r} ${y}A$r $r 0 1 1 ${x - r} ${y}Z"

    private fun dot(x: Double, y: Double) = "M$x ${y}H${x + 0.01}"

    /** 이빨 8개짜리 톱니. 이빨 하나가 정확히 위를 보게 해 상하좌우가 대칭이다. */
    private fun gear(): String = (0 until 8).flatMap { i ->
        listOf(-15.0 to 6.7, -9.5 to 8.9, 9.5 to 8.9, 15.0 to 6.7).map { (d, r) ->
            val a = Math.toRadians(i * 45.0 - 90 + d)
            String.format(Locale.ROOT, "%.2f %.2f", 12 + r * cos(a), 12 + r * sin(a))
        }
    }.joinToString("L", "M", "Z")

    val Menu = icon("menu", "M4 7H20M4 12H20M4 17H14")
    val Mic = icon("mic", box(9.0, 3.5, 15.0, 14.5, 3.0), "M5.5 11.5A6.5 6.5 0 0 0 18.5 11.5M12 18V20.5")
    val Stop = icon("stop", box(7.0, 7.0, 17.0, 17.0), fill = true)
    val ArrowUp = icon("arrow_up", "M12 19V5M6 11L12 5L18 11")
    val Back = icon("back", "M19 12H5M11 6L5 12L11 18")
    val Plus = icon("plus", "M12 5V19M5 12H19")
    val Close = icon("close", "M6.5 6.5L17.5 17.5M17.5 6.5L6.5 17.5")
    /** 크게 열기. */
    val Expand = icon("expand", "M14 4.5H19.5V10M19.5 4.5L13.5 10.5M10 19.5H4.5V14M4.5 19.5L10.5 13.5")
    val Check = icon("check", "M5 12.5L10 17.5L19 7")
    val Play = icon("play", "M8 6.6V17.4A1.2 1.2 0 0 0 9.8 18.4L18.4 13A1.2 1.2 0 0 0 18.4 11L9.8 5.6A1.2 1.2 0 0 0 8 6.6Z")
    val Settings = icon("settings", gear(), circle(12.0, 12.0, 2.8))
    val Copy = icon("copy", box(9.0, 9.0, 20.0, 20.0), "M15 9V6A2 2 0 0 0 13 4H6A2 2 0 0 0 4 6V13A2 2 0 0 0 6 15H9")
    val ThumbDown = icon(
        "thumb_down",
        "M17 4H18.8A2 2 0 0 1 20.8 6V11.5A2 2 0 0 1 18.8 13.5H17",
        "M17 4V13.5L12.6 20A2.4 2.4 0 0 1 10 17.2L10.7 14H5.6A2 2 0 0 1 3.7 11.5L5.2 5.5A2 2 0 0 1 7.1 4Z",
    )

    // ── 설정 메뉴용 ──

    val Speaker = icon(
        "speaker",
        "M12 5.5V18.5L7.5 15H5.5A2 2 0 0 1 3.5 13V11A2 2 0 0 1 5.5 9H7.5Z",
        "M15.2 9.3A3.8 3.8 0 0 1 15.2 14.7M17.8 6.6A7.6 7.6 0 0 1 17.8 17.4",
    )
    /** 네 갈래 별. */
    val Star = icon("star", "M12 3L14.2 9.8L21 12L14.2 14.2L12 21L9.8 14.2L3 12L9.8 9.8Z")
    val Bowl = icon("bowl", "M3.5 11.5H20.5A8.5 8.5 0 0 1 15 19.5H9A8.5 8.5 0 0 1 3.5 11.5Z", "M9 8V5M12 8V4M15 8V5")
    /** 성벽과 문. */
    val Palace = icon("palace", "M4 20V7H7V10H10V7H14V10H17V7H20V20Z", "M10 20V16A2 2 0 0 1 14 16V20")
    val Sun = icon("sun", circle(12.0, 12.0, 4.0), "M12 3V5M12 19V21M3 12H5M19 12H21M5.6 5.6L7 7M17 17L18.4 18.4M5.6 18.4L7 17M17 7L18.4 5.6")
    val Shield = icon(
        "shield",
        "M12 3.5L17.7 5.5A2 2 0 0 1 19 7.4V11.5C19 16 16 19 12 20.5C8 19 5 16 5 11.5V7.4A2 2 0 0 1 6.3 5.5Z",
        "M9 12L11.2 14.2L15 10",
    )
    val Sparkle = icon(
        "sparkle",
        "M10.5 5C11.2 10 13 11.8 18 12.5C13 13.2 11.2 15 10.5 20C9.8 15 8 13.2 3 12.5C8 11.8 9.8 10 10.5 5Z",
        "M18.5 3.5V7.5M16.5 5.5H20.5",
    )
    /** 책갈피를 끼운 수첩. */
    val Memory = icon("memory", box(5.0, 4.0, 19.0, 20.0), "M9.8 4V11L12 9.3L14.2 11V4")
    /** 쿠폰. */
    val Ticket = icon(
        "ticket",
        "M5.5 6H18.5A2 2 0 0 1 20.5 8V9.8A2.2 2.2 0 0 0 20.5 14.2V16A2 2 0 0 1 18.5 18H5.5A2 2 0 0 1 3.5 16V14.2A2.2 2.2 0 0 0 3.5 9.8V8A2 2 0 0 1 5.5 6Z",
        "M14.5 9.3V10.3M14.5 13.7V14.7",
    )
    val Server = icon("server", box(4.0, 4.0, 20.0, 11.0), box(4.0, 13.0, 20.0, 20.0), dot(7.5, 7.5), dot(7.5, 16.5), "M12 7.5H16.5M12 16.5H16.5")
    val Search = icon("search", circle(10.5, 10.5, 6.2), "M15 15L20 20")
    val Chart = icon("chart", "M4 20H20M7 16V12M12 16V5M17 16V9")
    /** 나란히 놓은 두 장. */
    val Compare = icon("compare", box(3.5, 5.0, 10.5, 19.0), box(13.5, 5.0, 20.5, 19.0), "M6 9H8M6 12H8M16 9H18M16 12H18")
    val Phone = icon(
        "phone",
        "M6 4H8.2A1.5 1.5 0 0 1 9.6 5L10.7 7.8A1.5 1.5 0 0 1 10.3 9.4L9 10.5C10 12.6 11.4 14 13.5 15L14.6 13.7A1.5 1.5 0 0 1 16.2 13.3L19 14.4A1.5 1.5 0 0 1 20 15.8V18A2 2 0 0 1 18 20C10.3 20 4 13.7 4 6A2 2 0 0 1 6 4Z",
    )
    val Alert = icon("alert", "M10.3 5L3.6 17A2 2 0 0 0 5.3 20H18.7A2 2 0 0 0 20.4 17L13.7 5A2 2 0 0 0 10.3 5Z", "M12 9.5V13", dot(12.0, 16.4))
    val Bell = icon(
        "bell",
        "M6.5 9.5A5.5 5.5 0 0 1 17.5 9.5C17.5 13.5 18.6 14.9 19.5 16A0.6 0.6 0 0 1 19 17H5A0.6 0.6 0 0 1 4.5 16C5.4 14.9 6.5 13.5 6.5 9.5Z",
        "M10 20H14",
    )
    val Calendar = icon("calendar", box(4.5, 5.5, 19.5, 20.0), "M4.5 10.5H19.5M8.5 3.5V7M15.5 3.5V7")
    val Bus = icon("bus", box(5.0, 4.0, 19.0, 17.5), "M5 11.5H19M7.5 17.5V20M16.5 17.5V20", dot(8.5, 14.5), dot(15.5, 14.5))
    val Train = icon("train", box(6.0, 3.5, 18.0, 16.5), "M6 10H18M9 16.5L6.5 20.5M15 16.5L17.5 20.5", dot(9.0, 13.3), dot(15.0, 13.3))
    /** 내릴 곳 표시와 길. */
    val Arrive = icon("arrive", "M12 15.5C8.8 12 7 10 7 8A5 5 0 0 1 17 8C17 10 15.2 12 12 15.5Z", dot(12.0, 8.0), "M4 20H20")
    val Battery = icon("battery", box(3.0, 7.5, 18.5, 16.5), "M21 10.5V13.5M6.5 10.5V13.5")
    val Moon = icon("moon", "M19.5 14.5A8 8 0 1 1 9.5 4.5A6.5 6.5 0 0 0 19.5 14.5Z")
    val Ruler = icon("ruler", box(3.0, 8.0, 21.0, 16.0), "M7 8V11M11 8V12.5M15 8V11M19 8V12.5")
    val Flag = icon("flag", "M6 20.5V4.5H18L15.2 8.8L18 13H6")
    val Download = icon("download", "M12 4V15.5M7 10.5L12 15.5L17 10.5M5 20H19")
}
