package dev.eve.assistant.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 라이브러리 없이 직접 그린 선 아이콘(24dp). 색은 Icon의 tint로. */
object EveIcons {
    private fun icon(name: String, fill: Boolean = false, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = if (fill) SolidColor(Color.Black) else null,
                stroke = if (fill) null else SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    val Menu = icon("menu") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(4f, 12f); lineTo(20f, 12f)
        moveTo(4f, 17f); lineTo(14f, 17f)
    }

    val Mic = icon("mic") {
        // 몸통
        moveTo(9f, 6f)
        arcTo(3f, 3f, 0f, false, true, 15f, 6f)
        lineTo(15f, 11f)
        arcTo(3f, 3f, 0f, false, true, 9f, 11f)
        close()
        // 받침
        moveTo(5.5f, 10.5f)
        arcTo(6.5f, 6.5f, 0f, false, false, 18.5f, 10.5f)
        moveTo(12f, 17f); lineTo(12f, 20.5f)
    }

    val Stop = icon("stop", fill = true) {
        moveTo(8f, 7f); lineTo(16f, 7f)
        quadTo(17f, 7f, 17f, 8f); lineTo(17f, 16f)
        quadTo(17f, 17f, 16f, 17f); lineTo(8f, 17f)
        quadTo(7f, 17f, 7f, 16f); lineTo(7f, 8f)
        quadTo(7f, 7f, 8f, 7f); close()
    }

    val ArrowUp = icon("arrow_up") {
        moveTo(12f, 19f); lineTo(12f, 5f)
        moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f)
    }

    val Back = icon("back") {
        moveTo(19f, 12f); lineTo(5f, 12f)
        moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
    }

    val Plus = icon("plus") {
        moveTo(12f, 5f); lineTo(12f, 19f)
        moveTo(5f, 12f); lineTo(19f, 12f)
    }

    val Close = icon("close") {
        moveTo(6f, 6f); lineTo(18f, 18f)
        moveTo(18f, 6f); lineTo(6f, 18f)
    }

    val Play = icon("play") {
        moveTo(8f, 5.5f); lineTo(18f, 12f); lineTo(8f, 18.5f); close()
    }

    val Settings = icon("settings") {
        // 톱니 바깥: 8개 이빨을 가진 원형 윤곽을 선분으로 근사
        val cx = 12f; val cy = 12f
        val outer = 8.6f; val inner = 6.6f
        val teeth = 8
        for (i in 0 until teeth * 4) {
            val a = Math.toRadians((i * 360.0 / (teeth * 4)) - 90.0 + 360.0 / (teeth * 8))
            val r = if ((i / 2) % 2 == 0) outer else inner
            val x = cx + (r * Math.cos(a)).toFloat()
            val y = cy + (r * Math.sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
        // 가운데 구멍
        moveTo(15f, 12f)
        arcTo(3f, 3f, 0f, true, true, 9f, 12f)
        arcTo(3f, 3f, 0f, true, true, 15f, 12f)
    }

    val Copy = icon("copy") {
        // 뒤 장
        moveTo(15f, 5.5f); lineTo(15f, 5f)
        quadTo(15f, 4f, 14f, 4f); lineTo(6f, 4f)
        quadTo(5f, 4f, 5f, 5f); lineTo(5f, 14f)
        quadTo(5f, 15f, 6f, 15f); lineTo(6.5f, 15f)
        // 앞 장
        moveTo(10f, 9f); lineTo(18f, 9f)
        quadTo(19f, 9f, 19f, 10f); lineTo(19f, 19f)
        quadTo(19f, 20f, 18f, 20f); lineTo(10f, 20f)
        quadTo(9f, 20f, 9f, 19f); lineTo(9f, 10f)
        quadTo(9f, 9f, 10f, 9f); close()
    }

    val ThumbDown = icon("thumb_down") {
        // 소매
        moveTo(17f, 4f); lineTo(20f, 4f); lineTo(20f, 13f); lineTo(17f, 13f); close()
        // 손
        moveTo(17f, 13f); lineTo(13f, 20f)
        quadTo(10.5f, 20f, 10.5f, 17.5f); lineTo(11.2f, 14.5f); lineTo(5.5f, 14.5f)
        quadTo(3.6f, 14.5f, 4f, 12.5f); lineTo(5.3f, 5.6f)
        quadTo(5.7f, 4f, 7.3f, 4f); lineTo(17f, 4f)
    }

    // ── 설정 메뉴용 ──

    val Speaker = icon("speaker") {
        moveTo(4f, 9.5f); lineTo(7.5f, 9.5f); lineTo(12f, 5.5f); lineTo(12f, 18.5f); lineTo(7.5f, 14.5f); lineTo(4f, 14.5f); close()
        moveTo(15f, 9.5f)
        arcTo(3.6f, 3.6f, 0f, false, true, 15f, 14.5f)
        moveTo(17.5f, 7f)
        arcTo(7f, 7f, 0f, false, true, 17.5f, 17f)
    }

    val Shield = icon("shield") {
        moveTo(12f, 3.5f); lineTo(19f, 6f); lineTo(19f, 11.5f)
        quadTo(19f, 17.5f, 12f, 20.5f)
        quadTo(5f, 17.5f, 5f, 11.5f)
        lineTo(5f, 6f); close()
        moveTo(9f, 12f); lineTo(11.2f, 14.2f); lineTo(15f, 9.8f)
    }

    val Sparkle = icon("sparkle") {
        moveTo(10.5f, 5f)
        quadTo(11.3f, 11.7f, 18f, 12.5f)
        quadTo(11.3f, 13.3f, 10.5f, 20f)
        quadTo(9.7f, 13.3f, 3f, 12.5f)
        quadTo(9.7f, 11.7f, 10.5f, 5f); close()
        moveTo(18.5f, 3.5f); lineTo(18.5f, 7.5f)
        moveTo(16.5f, 5.5f); lineTo(20.5f, 5.5f)
    }

    val Bookmark = icon("bookmark") {
        moveTo(7f, 4f); lineTo(17f, 4f); lineTo(17f, 20f); lineTo(12f, 16f); lineTo(7f, 20f); close()
    }

    val Search = icon("search") {
        moveTo(16.5f, 10.5f)
        arcTo(6f, 6f, 0f, true, true, 4.5f, 10.5f)
        arcTo(6f, 6f, 0f, true, true, 16.5f, 10.5f)
        moveTo(15f, 15f); lineTo(20f, 20f)
    }

    val Chart = icon("chart") {
        moveTo(4f, 20f); lineTo(20f, 20f)
        moveTo(7f, 16f); lineTo(7f, 12f)
        moveTo(12f, 16f); lineTo(12f, 5f)
        moveTo(17f, 16f); lineTo(17f, 9f)
    }

    val Phone = icon("phone") {
        moveTo(5f, 4f); lineTo(8.5f, 4f); lineTo(10.3f, 8.5f); lineTo(8.2f, 10.2f)
        quadTo(10f, 14f, 13.8f, 15.8f)
        lineTo(15.5f, 13.7f); lineTo(20f, 15.5f); lineTo(20f, 19f)
        quadTo(20f, 20f, 19f, 20f)
        quadTo(4f, 19.5f, 4f, 5f)
        quadTo(4f, 4f, 5f, 4f); close()
    }

    val Alert = icon("alert") {
        moveTo(12f, 4f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
        moveTo(12f, 10f); lineTo(12f, 13.5f)
        moveTo(12f, 16.4f); lineTo(12f, 16.5f)
    }

    val Bell = icon("bell") {
        moveTo(5f, 17f)
        quadTo(7f, 15f, 7f, 10f)
        arcTo(5f, 5f, 0f, false, true, 17f, 10f)
        quadTo(17f, 15f, 19f, 17f); close()
        moveTo(10f, 20f); lineTo(14f, 20f)
    }

    val Calendar = icon("calendar") {
        moveTo(5f, 6f); lineTo(19f, 6f); lineTo(19f, 20f); lineTo(5f, 20f); close()
        moveTo(5f, 10.5f); lineTo(19f, 10.5f)
        moveTo(8.5f, 3.5f); lineTo(8.5f, 7f)
        moveTo(15.5f, 3.5f); lineTo(15.5f, 7f)
    }

    val Bus = icon("bus") {
        moveTo(7f, 4f); lineTo(17f, 4f)
        quadTo(19f, 4f, 19f, 6f); lineTo(19f, 17.5f); lineTo(5f, 17.5f); lineTo(5f, 6f)
        quadTo(5f, 4f, 7f, 4f); close()
        moveTo(5f, 11.5f); lineTo(19f, 11.5f)
        moveTo(8.5f, 14.5f); lineTo(8.6f, 14.5f)
        moveTo(15.4f, 14.5f); lineTo(15.5f, 14.5f)
        moveTo(7.5f, 17.5f); lineTo(7.5f, 20f)
        moveTo(16.5f, 17.5f); lineTo(16.5f, 20f)
    }

    val Flag = icon("flag") {
        moveTo(6f, 20.5f); lineTo(6f, 4f); lineTo(18.5f, 4f); lineTo(15.5f, 8.5f); lineTo(18.5f, 13f); lineTo(6f, 13f)
    }

    val Download = icon("download") {
        moveTo(12f, 4f); lineTo(12f, 15f)
        moveTo(7f, 10.5f); lineTo(12f, 15.5f); lineTo(17f, 10.5f)
        moveTo(5f, 20f); lineTo(19f, 20f)
    }
}
