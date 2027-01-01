package dev.eve.assistant.widget

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withTranslation
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleFaceArt
import dev.eve.assistant.ui.CalendarCards
import dev.eve.assistant.ui.ConfirmCard
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.EveIcons
import dev.eve.assistant.ui.Mood
import dev.eve.assistant.ui.UiMessage
import dev.eve.assistant.voice.MicState
import dev.eve.assistant.voice.VoiceHelper
import eve.core.widget.Ball
import eve.core.widget.StretchBar
import eve.core.widget.StretchShape
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import eve.core.widget.Box as Area

/** 확인 카드가 들어갈 만한 높이. 바 아래에 이만큼 없으면 위에 띄운다. */
private const val PANEL_DP = 240

/**
 * @param cell 누른 위젯의 화면 위치. 모르면 화면 아래 가운데.
 * @param before 열기 전의 마지막 말. 여기서 다시 보여 주지 않는다.
 */
@Composable
fun VilleBar(
    app: EveApp, voice: VoiceHelper, cell: Area?, before: UiMessage?, closing: Boolean,
    onShown: () -> Unit, onClose: () -> Unit, onClosed: () -> Unit, onOpenApp: () -> Unit,
) {
    var screen by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged {
        // 화면을 돌리면 위젯 자리가 바뀌니 닫는다.
        if (screen != IntSize.Zero && screen != it) onClosed() else screen = it
    }.clickable(null, null, onClickLabel = "닫기", onClick = onClose)) {
        if (screen != IntSize.Zero) Stretched(app, voice, cell, screen, before, closing, onShown, onClose, onClosed, onOpenApp)
    }
}

@Composable
private fun Stretched(
    app: EveApp, voice: VoiceHelper, cell: Area?, screen: IntSize, before: UiMessage?, closing: Boolean,
    onShown: () -> Unit, onClose: () -> Unit, onClosed: () -> Unit, onOpenApp: () -> Unit,
) {
    val density = LocalDensity.current
    val dp = density.density
    val view = LocalView.current
    val insets = WindowInsets.safeDrawing
    val direction = LocalLayoutDirection.current
    val safe = Area(
        insets.getLeft(density, direction).toFloat(), insets.getTop(density).toFloat(),
        (screen.width - insets.getRight(density, direction)).toFloat(), (screen.height - insets.getBottom(density)).toFloat(),
    )
    val bar = remember(safe) {
        val at = IntArray(2).also(view::getLocationOnScreen)
        val spot = cell?.let { Area(it.left - at[0], it.top - at[1], it.right - at[0], it.bottom - at[1]) }
            ?: Area(safe.centerX - 40 * dp, safe.bottom - 140 * dp, safe.centerX + 40 * dp, safe.bottom - 60 * dp)
        StretchBar.of(spot, ballIn(spot, dp), safe, dp)
    }

    val stretch = remember { Animatable(0f) }
    LaunchedEffect(closing) {
        if (closing) {
            stretch.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
            onClosed()
        } else {
            onShown()
            stretch.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 230f))
        }
    }

    val c = app.controller
    val mic by voice.mic.collectAsState()
    val speaking by voice.speaking.collectAsState()
    val busy by c.busy.collectAsState()
    val draft by c.draft.collectAsState()
    val messages by c.messages.collectAsState()
    val ask by c.gate.pending.collectAsState()
    val calendar by app.calendarJournal.state.collectAsState()
    val calendarBefore = remember { calendar }
    val last = messages.lastOrNull()?.takeIf { it !== before }

    var heard by remember { mutableStateOf(false) }
    LaunchedEffect(mic) { if (mic == MicState.LISTENING) heard = true }

    val answer = last?.takeIf { !it.fromUser }?.text
    val text = when {
        mic == MicState.LISTENING -> "듣는 중… 말하세요"
        mic == MicState.PREPARING -> "마이크 준비 중…"
        ask != null -> "이대로 할까요?"
        busy -> draft ?: last?.text ?: "생각 중…"
        answer != null -> answer
        // 누르자마자 듣기 시작한다. 쉬는 말은 듣다가 직접 멈췄을 때만 보인다.
        else -> if (heard) "눌러서 말하기" else "마이크 준비 중…"
    }
    val mood = when { mic != MicState.OFF -> Mood.LISTENING; busy -> Mood.THINKING; else -> Mood.IDLE }

    val calendarAsks = calendar.pending.size > calendarBefore.pending.size
    val resting = mic == MicState.OFF && !busy && !speaking && ask == null && !calendarAsks
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(resting, text) {
        if (!resting) return@LaunchedEffect
        delay(StretchBar.holdMs(text))
        close()
    }

    Mochi(bar, stretch, mood)

    val box = bar.box
    fun px(v: Float) = with(density) { v.toDp() }
    val shown = Modifier.graphicsLayer { alpha = ((stretch.value - 0.6f) / 0.4f).coerceIn(0f, 1f) }
    Row(
        Modifier.absoluteOffset { IntOffset(box.left.roundToInt(), box.top.roundToInt()) }
            .size(px(box.width), px(box.height))
            .clickable(null, null, onClickLabel = when { busy -> "멈추기"; mic != MicState.OFF -> "그만 듣기"; else -> "말하기" }) {
                if (busy) c.stop() else voice.toggleMic()
            }
            .then(shown)
            .absolutePadding(
                left = if (bar.faceOnRight) 20.dp else px(box.height) + 8.dp,
                right = if (bar.faceOnRight) px(box.height) + 8.dp else 14.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, color = EveColors.OnUserBubble, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (answer != null && mood == Mood.IDLE) IconButton(onOpenApp) {
            Icon(EveIcons.Expand, "앱에서 보기", Modifier.size(20.dp), tint = EveColors.OnUserBubble)
        }
    }

    if (!closing) {
        val below = screen.height - box.bottom > PANEL_DP * dp
        Box(
            Modifier.absoluteOffset { IntOffset(box.left.roundToInt(), 0) }.width(px(box.width)).fillMaxSize()
                .padding(top = if (below) px(box.bottom) + 10.dp else 0.dp, bottom = if (below) 0.dp else px(screen.height - box.top) + 10.dp),
            contentAlignment = if (below) Alignment.TopCenter else Alignment.BottomCenter,
        ) {
            // 카드의 빈 곳을 눌러도 닫히지 않게.
            Column(Modifier.clickable(null, null) {}) {
                ConfirmCard(c.gate)
                if (calendar != calendarBefore) CalendarCards(app)
            }
        }
    }
}

/** 위젯 그림 속 둥근 몸의 자리. 위젯은 여백을 뺀 정사각형을 가운데에 그린다. */
private fun ballIn(cell: Area, dp: Float): Ball {
    val side = minOf(cell.width, cell.height) - 2 * VilleWidget.PADDING_DP * dp
    val top = cell.top + (cell.height - side) / 2
    return Ball(cell.centerX, top + side * VilleFaceArt.CENTER_Y, side * VilleFaceArt.RADIUS)
}

/** 떡처럼 늘어나는 빌레의 몸. 얼굴은 머리 쪽 끝에 붙어 있다. */
@Composable
private fun Mochi(bar: StretchBar, stretch: Animatable<Float, AnimationVector1D>, mood: Mood) {
    val eyes by animateFloatAsState(if (mood == Mood.LISTENING) 1.25f else 1f, tween(220), label = "eyes")
    val look = remember { Animatable(0f) }
    LaunchedEffect(mood) {
        if (mood == Mood.THINKING) {
            look.animateTo(-9f, tween(300))
            look.animateTo(9f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse))
        } else look.animateTo(0f, tween(200))
    }
    val body = remember(bar) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, bar.box.top, 0f, bar.box.bottom,
                intArrayOf(android.graphics.Color.WHITE, 0xFFF4F3EF.toInt(), 0xFFD6D3CB.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
    }
    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val s = bar.shapeAt(stretch.value, stretch.velocity)
        val size = s.head.r / VilleFaceArt.RADIUS
        path.trace(s)
        drawIntoCanvas {
            val n = it.nativeCanvas
            val x = s.head.x - size / 2
            val y = s.head.y - size * VilleFaceArt.CENTER_Y
            val open = stretch.value.coerceIn(0f, 1f)
            // 귀는 몸의 양 끝에 하나씩 붙어 있어, 몸이 늘어나면 꼬리 쪽 귀가 끌려간다.
            for (end in listOf(s.head, s.tail)) {
                val left = (end === s.head) != bar.faceOnRight
                val side = end.r / VilleFaceArt.RADIUS
                n.withTranslation(end.x - side / 2, end.y - side * VilleFaceArt.CENTER_Y) { VilleFaceArt.ears(this, side, left, !left) }
            }
            n.drawPath(path, body)
            n.drawCircle(s.head.x, s.head.y, s.head.r, body)
            n.withTranslation(x, y) {
                // 위젯일 땐 둥근 구슬, 늘어날수록 바와 한 몸.
                VilleFaceArt.ball(this, size, 1 - open)
                VilleFaceArt.visor(this, size, eyes, look.value)
            }
        }
    }
}

/** 머리 반원 → 잘록한 허리 → 꼬리 반원 → 허리. */
private fun Path.trace(s: StretchShape) {
    rewind()
    val (h, t) = s.head to s.tail
    val right = t.x >= h.x
    val mid = (h.x + t.x) / 2
    val step = (t.x - h.x) / 4
    moveTo(h.x, h.y - h.r)
    cubicTo(h.x + step, h.y - h.r, mid - step, h.y - s.neck, mid, h.y - s.neck)
    cubicTo(mid + step, t.y - s.neck, t.x - step, t.y - t.r, t.x, t.y - t.r)
    arcTo(RectF(t.x - t.r, t.y - t.r, t.x + t.r, t.y + t.r), -90f, if (right) 180f else -180f)
    cubicTo(t.x - step, t.y + t.r, mid + step, t.y + s.neck, mid, t.y + s.neck)
    cubicTo(mid - step, h.y + s.neck, h.x + step, h.y + h.r, h.x, h.y + h.r)
    arcTo(RectF(h.x - h.r, h.y - h.r, h.x + h.r, h.y + h.r), 90f, if (right) 180f else -180f)
    close()
}
