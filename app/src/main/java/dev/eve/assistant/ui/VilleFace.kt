package dev.eve.assistant.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay

/** 빌레의 기분. 눈으로만 나타낸다. */
enum class Mood { IDLE, LISTENING, THINKING }

private val Porcelain = Brush.radialGradient(
    0f to Color.White, 0.45f to Color(0xFFF1F0EC), 0.8f to Color(0xFFCFCCC4), 1f to Color(0xFF9C998F),
    center = Offset(-20f, -31f), radius = 109f,
)
private val Visor = Brush.verticalGradient(0f to Color.Black, 0.6f to Color(0xFF0E1016), 1f to Color(0xFF22252E), startY = -30f, endY = 28f)
private val Eye = EveColors.Accent
private val EyeCore = Color(0xFFE6F5FF)

/** 앱 아이콘과 같은 흰 구체. 쉴 땐 가끔 깜빡이고, 들을 땐 눈이 커지고, 생각할 땐 눈을 굴린다. */
@Composable
fun VilleFace(mood: Mood, size: Dp, modifier: Modifier = Modifier) {
    val open by animateFloatAsState(if (mood == Mood.LISTENING) 1.25f else 1f, tween(220), label = "open")
    val blink = remember { Animatable(1f) }
    val look = remember { Animatable(0f) }
    LaunchedEffect(mood) {
        blink.snapTo(1f)
        // 쉴 때 계속 그리면 배터리를 먹으니 깜빡일 때만 움직인다.
        while (mood == Mood.IDLE) {
            delay(4200)
            blink.animateTo(0.1f, tween(90))
            blink.animateTo(1f, tween(130))
        }
    }
    LaunchedEffect(mood) {
        if (mood == Mood.THINKING) {
            look.animateTo(-9f, tween(300))
            look.animateTo(9f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse))
        } else look.animateTo(0f, tween(200))
    }
    // 옆에 늘 같은 뜻의 글자가 있어 화면 읽기에는 따로 알리지 않는다.
    Canvas(modifier.size(size)) {
        // 원점은 구체 가운데, 구체 반지름 70. 귀까지 들어가게 조금 내려 그린다.
        translate(center.x, center.y + this.size.height * 0.06f) {
            scale(this.size.width / 176f, pivot = Offset.Zero) { face(blink.value * open, look.value) }
        }
    }
}

private fun DrawScope.face(eyeOpen: Float, look: Float) {
    for (side in listOf(-46f, 46f)) rotate(side - 10f, Offset.Zero) { translate(0f, -60f) { ear() } }
    drawCircle(Porcelain, 70f, Offset.Zero)
    translate(7f, -6f) {
        rotate(-9f, Offset.Zero) {
            drawRoundRect(Color(0xFFB8B4AB), Offset(-53f, -30f), Size(106f, 58f), CornerRadius(26f))
            drawRoundRect(Visor, Offset(-51f, -28f), Size(102f, 54f), CornerRadius(24f))
            for (x in listOf(-13f, 21f)) eye(x + look, eyeOpen)
        }
    }
}

private fun DrawScope.ear() {
    val outer = Path().apply { moveTo(-11f, 6f); quadraticTo(-13f, -22f, 0f, -30f); quadraticTo(13f, -22f, 11f, 6f); close() }
    drawPath(outer, Color(0xFFE2E0DA))
    val inner = Path().apply { moveTo(-4f, -6f); quadraticTo(-4f, -20f, 0f, -24f); quadraticTo(4f, -20f, 4f, -6f); close() }
    drawPath(inner, Color(0xFF0E1016))
}

private fun DrawScope.eye(x: Float, open: Float) {
    fun bar(w: Float, h: Float, c: Color) =
        drawRoundRect(c, Offset(x - w / 2, -2f - h / 2), Size(w, h), CornerRadius(minOf(w, h) / 2))
    val h = 26f * open
    bar(22f, h + 8f, Eye.copy(alpha = 0.22f))
    bar(14f, h, Eye)
    bar(8f, (h - 6f).coerceAtLeast(1.5f), EyeCore)
}
