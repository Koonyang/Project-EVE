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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import dev.eve.assistant.card.VilleFaceArt
import kotlinx.coroutines.delay

/** 빌레의 기분. 눈으로만 나타낸다. */
enum class Mood { IDLE, LISTENING, THINKING }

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
        drawIntoCanvas { VilleFaceArt.draw(it.nativeCanvas, this.size.width, blink.value * open, look.value) }
    }
}
