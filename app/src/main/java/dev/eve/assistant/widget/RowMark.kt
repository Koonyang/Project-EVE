package dev.eve.assistant.widget

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.eve.assistant.EveApp
import dev.eve.assistant.game.Genshin
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.EveIcons
import eve.core.card.BarMark
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 카드 줄 앞의 그림: 게임은 그 앱의 아이콘, 날씨는 그린 하늘. 뜻은 옆 글에 다 있어 읽어 주지 않는다. */
@Composable
internal fun RowMark(app: EveApp, mark: BarMark) = Box(Modifier.size(MARK_DP.dp, if (mark in LISTS) 22.dp else MARK_DP.dp), contentAlignment = Alignment.Center) {
    when (mark) {
        BarMark.GENSHIN -> GameIcon(app, Genshin.PACKAGE)
        BarMark.SILVER -> GameIcon(app, app.settings.silverPackage)
        BarMark.EVENT -> Icon(EveIcons.Calendar, null, Modifier.size(22.dp), tint = EveColors.Accent)
        BarMark.PERK -> Icon(EveIcons.Ticket, null, Modifier.size(22.dp), tint = EveColors.Accent)
        BarMark.SPEND -> Icon(EveIcons.Chart, null, Modifier.size(22.dp), tint = EveColors.Accent)
        else -> Canvas(Modifier.size(MARK_DP.dp)) { scale(size.width / 32f, Offset.Zero) { sky(mark) } }
    }
}

internal const val MARK_DP = 36

/** 그림이 글 한 줄 높이인 묶음. */
internal val LISTS = setOf(BarMark.EVENT, BarMark.PERK, BarMark.SPEND)

@Composable
private fun GameIcon(app: EveApp, pkg: String?) {
    val icon = remember(pkg) { pkg?.let { runCatching { app.packageManager.getApplicationIcon(it).toBitmap(108, 108).asImageBitmap() }.getOrNull() } }
    if (icon != null) Image(icon, null, Modifier.size(MARK_DP.dp).clip(RoundedCornerShape(10.dp)))
    else Icon(EveIcons.Star, null, Modifier.size(24.dp), tint = EveColors.Accent)
}

private val Warm = Color(0xFFFFC857)
private val Cloud = Color(0xFFDCE6EE)
private val Gray = Color(0xFF9AA8B4)

/** 32x32 안에 그린다. */
private fun DrawScope.sky(mark: BarMark) {
    fun sun(x: Float, y: Float, r: Float) {
        drawCircle(Warm, r, Offset(x, y))
        for (i in 0 until 8) {
            val a = (i * PI / 4).toFloat(); val d = Offset(cos(a), sin(a))
            drawLine(Warm, Offset(x, y) + d * (r * 1.45f), Offset(x, y) + d * (r * 1.95f), 2f, StrokeCap.Round)
        }
    }
    fun cloud(top: Float, color: Color) {
        drawCircle(color, 5f, Offset(10f, top + 9f))
        drawCircle(color, 7f, Offset(17f, top + 7f))
        drawCircle(color, 4.5f, Offset(24f, top + 9.5f))
        drawRoundRect(color, Offset(5f, top + 8f), Size(23.5f, 6f), CornerRadius(3f))
    }
    fun falls(draw: (Offset) -> Unit) = listOf(Offset(10f, 23f), Offset(16.5f, 25f), Offset(23f, 23f)).forEach(draw)
    when (mark) {
        BarMark.PARTLY -> { sun(20f, 11f, 5f); cloud(11f, Cloud) }
        BarMark.CLOUD -> cloud(9f, Cloud)
        BarMark.FOG -> { cloud(4f, Gray); for (y in listOf(22f, 26.5f)) drawLine(Cloud, Offset(6f, y), Offset(27f, y), 2f, StrokeCap.Round) }
        BarMark.RAIN -> { cloud(4f, Cloud); falls { drawLine(EveColors.Accent, it, it + Offset(-1.5f, 4.5f), 2.2f, StrokeCap.Round) } }
        BarMark.SNOW -> { cloud(4f, Cloud); falls { drawCircle(Color.White, 1.8f, it + Offset(0f, 2f)) } }
        else -> sun(16f, 16f, 6.5f)
    }
}
