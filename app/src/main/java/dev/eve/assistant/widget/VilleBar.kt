package dev.eve.assistant.widget

import android.graphics.LinearGradient
import android.graphics.Matrix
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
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
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleFaceArt
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.EveIcons
import dev.eve.assistant.ui.Mood
import dev.eve.assistant.ui.UiMessage
import dev.eve.assistant.voice.MicState
import dev.eve.assistant.voice.VoiceHelper
import eve.core.calendar.CalChange
import eve.core.widget.Ball
import eve.core.widget.StretchBar
import eve.core.widget.StretchShape
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import eve.core.widget.Box as Area

/** 4x2로 늘어날 때 가장 큰 높이. 넘치는 내용은 안에서 넘겨 본다. */
private const val PANEL_DP = 240
/** 화면 둘레의 하얀 테두리. 글이 그 위로 넘치지 않게 한다. */
private const val RIM_DP = 6
/** 카드나 긴 답을 보여 주고 저절로 줄어들기까지의 한도. */
private const val READ_MS = 30_000L

/**
 * @param cell 누른 위젯의 화면 위치. 모르면 화면 아래 가운데.
 * @param scale 홈 화면이 위젯을 줄여 그린 비율. [cell]의 크기는 줄이기 전 값이다.
 * @param visible 위젯 얼굴이 사라지기를 기다리는 동안 false. 그리지 않고 늘어나지도 않는다.
 * @param before 열기 전의 마지막 말. 여기서 다시 보여 주지 않는다.
 * @param staged 답과 함께 온 카드나 바코드.
 * @param onDrawn 바가 위젯 자리에 처음 그려졌다. 돌아오면 늘어나기 시작한다.
 * @param onBarcode 바코드가 보이는 동안 true(화면을 밝게).
 */
@Composable
fun VilleBar(
    app: EveApp, voice: VoiceHelper, cell: Area?, scale: Float, visible: Boolean, before: UiMessage?, staged: BarPanel?, closing: Boolean,
    onDrawn: suspend () -> Unit, onClose: () -> Unit, onClosed: () -> Unit, onOpenApp: () -> Unit,
    onBarcode: (Boolean) -> Unit, onBigBarcode: (String) -> Unit,
) {
    var screen by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (visible) 1f else 0f }.onSizeChanged {
        // 화면을 돌리면 위젯 자리가 바뀌니 닫는다.
        if (screen != IntSize.Zero && screen != it) onClosed() else screen = it
    }.clickable(null, null, onClickLabel = "닫기", onClick = onClose)) {
        if (screen != IntSize.Zero) ScreenType {
            Stretched(app, voice, cell, scale, visible, screen, before, staged, closing, onDrawn, onClose, onClosed, onOpenApp, onBarcode, onBigBarcode)
        }
    }
}

@Composable
private fun Stretched(
    app: EveApp, voice: VoiceHelper, cell: Area?, scale: Float, visible: Boolean, screen: IntSize, before: UiMessage?, staged: BarPanel?, closing: Boolean,
    onDrawn: suspend () -> Unit, onClose: () -> Unit, onClosed: () -> Unit, onOpenApp: () -> Unit,
    onBarcode: (Boolean) -> Unit, onBigBarcode: (String) -> Unit,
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
        StretchBar.of(spot, ballIn(spot, dp, if (cell == null) 1f else scale), safe, dp)
    }

    val stretch = remember { Animatable(0f) }
    /** 늘어나기 전에 제자리에서 부푸는 정도. 위젯 얼굴을 덮고 있는 동안 멈춰 보이지 않게 한다. */
    val swell = remember { Animatable(0f) }
    /** 4x1에서 더 늘어난 높이(px). */
    val drop = remember { Animatable(0f) }
    LaunchedEffect(closing, visible) {
        if (closing) {
            launch { swell.animateTo(0f, tween(120)) }
            val panelBack = launch { drop.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 420f)) }
            stretch.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
            panelBack.join()
            onClosed()
        } else if (visible) {
            launch { swell.animateTo(1f, tween(140)) }
            repeat(2) { withFrameNanos {} } // 첫 그림이 화면에 나갈 때까지
            onDrawn()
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
    /** 두 줄에 다 안 들어가는 답. */
    var tooLong by remember { mutableStateOf<String?>(null) }
    var seen by remember { mutableStateOf(emptyList<CalChange>()) }
    val calendarAsk = calendar.pending.lastOrNull { it !in calendarBefore.pending }
    val calendarDone = calendar.changes.filter { it !in calendarBefore.changes && it !in seen }.takeLast(3)
    val panel: BarPanel? = when {
        closing -> null
        ask != null -> BarPanel.Ask(ask!!)
        calendarAsk != null -> BarPanel.CalendarAsk(calendarAsk)
        calendarDone.isNotEmpty() -> BarPanel.CalendarDone(calendarDone)
        staged != null -> staged
        answer != null && answer == tooLong -> BarPanel.Long(answer)
        else -> null
    }
    val text = when {
        mic == MicState.LISTENING -> "듣는 중… 말하세요"
        mic == MicState.PREPARING -> "마이크 준비 중…"
        ask != null -> "이대로 할까요?"
        busy -> draft ?: last?.text ?: "생각 중…"
        // 긴 답은 아래에 다 보이니 여기엔 물어본 말을 둔다.
        panel is BarPanel.Long -> messages.lastOrNull { it.fromUser }?.text ?: app.settings.assistantName
        answer != null -> answer
        // 누르자마자 듣기 시작한다. 쉬는 말은 듣다가 직접 멈췄을 때만 보인다.
        else -> if (heard) "눌러서 말하기" else "마이크 준비 중…"
    }
    val mood = when { mic != MicState.OFF -> Mood.LISTENING; busy -> Mood.THINKING; else -> Mood.IDLE }

    val scroll = rememberScrollState()
    val resting = mic == MicState.OFF && !busy && !speaking && panel?.stays != true && !scroll.isScrollInProgress
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(resting, text, panel) {
        if (!resting) return@LaunchedEffect
        delay(if (panel == null) StretchBar.holdMs(text) else StretchBar.holdMs(text + panel.text, READ_MS))
        close()
    }
    val code = panel is BarPanel.Code
    LaunchedEffect(code) { onBarcode(code) }

    val down = remember(bar) { bar.opensDown(safe, PANEL_DP * dp) }
    var panelHeight by remember { mutableIntStateOf(0) }
    val target = if (panel == null) 0 else panelHeight
    LaunchedEffect(target, closing) {
        if (!closing) drop.animateTo(target.toFloat(), spring(dampingRatio = 0.58f, stiffness = 240f))
    }
    LaunchedEffect(panel) { scroll.scrollTo(0) }

    Mochi(bar, stretch, swell, drop, down, mood)

    val box = bar.box
    fun px(v: Float) = with(density) { v.toDp() }
    // 얼굴이 오른쪽이면 글이 꼬리 쪽에서 시작하니, 화면이 거기까지 늘어난 뒤에 띄운다.
    val from = if (bar.faceOnRight) 0.9f else 0.6f
    val shown = Modifier.graphicsLayer { alpha = ((stretch.value - from) / (1 - from)).coerceIn(0f, 1f) }
    Row(
        Modifier.absoluteOffset { IntOffset(box.left.roundToInt(), box.top.roundToInt()) }
            .size(px(box.width), px(box.height))
            .clickable(null, null, onClickLabel = when { busy -> "멈추기"; mic != MicState.OFF -> "그만 듣기"; else -> "말하기" }) {
                if (busy) c.stop() else voice.toggleMic()
            }
            .then(shown)
            .absolutePadding(
                left = if (bar.faceOnRight) 20.dp else px(box.height) + 4.dp,
                right = if (bar.faceOnRight) px(box.height) + 4.dp else 16.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, color = EveColors.Text, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.hasVisualOverflow && text == answer) tooLong = answer },
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (answer != null && mood == Mood.IDLE) IconButton(onOpenApp) {
            Icon(EveIcons.Expand, "앱에서 보기", Modifier.size(20.dp), tint = EveColors.Text)
        }
    }

    if (panel != null) Box(
        Modifier.absoluteOffset { IntOffset(box.left.roundToInt(), if (down) box.bottom.roundToInt() else box.top.roundToInt() - panelHeight) }
            .width(px(box.width))
            .heightIn(max = px(minOf(PANEL_DP * dp, bar.room(safe, down, dp))))
            .onSizeChanged { panelHeight = it.height }
            // 화면이 늘어난 만큼만 보인다.
            .drawWithContent {
                val shownTo = (drop.value - RIM_DP * dp).coerceIn(0f, size.height)
                clipRect(top = if (down) 0f else size.height - shownTo, bottom = if (down) shownTo else size.height) { this@drawWithContent.drawContent() }
            }
            // 카드의 빈 곳을 눌러도 닫히지 않게.
            .clickable(null, null) {}
            .padding(start = 14.dp, end = 14.dp, top = if (down) 2.dp else 16.dp, bottom = if (down) 16.dp else 2.dp)
            .verticalScroll(scroll),
    ) { PanelContent(app, panel, onBigBarcode) { seen = seen + it } }
}

/** 위젯 그림 속 둥근 몸의 자리. 위젯은 여백을 뺀 정사각형을 가운데에 그리고, 홈 화면이 왼쪽 위를 기준으로 [scale]배 한 것처럼 보인다. */
private fun ballIn(cell: Area, dp: Float, scale: Float): Ball {
    val side = minOf(cell.width, cell.height) - 2 * VilleWidget.PADDING_DP * dp
    val top = (cell.height - side) / 2
    return Ball(cell.left + cell.width / 2 * scale, cell.top + (top + side * VilleFaceArt.CENTER_Y) * scale, side * VilleFaceArt.RADIUS * scale)
}

/** 떡처럼 늘어나는 빌레의 몸과 검은 화면. 눈은 머리 쪽 끝에 남고, 글과 카드는 이 화면 위에 놓인다. */
@Composable
private fun Mochi(bar: StretchBar, stretch: Animatable<Float, AnimationVector1D>, swell: Animatable<Float, AnimationVector1D>, drop: Animatable<Float, AnimationVector1D>, down: Boolean, mood: Mood) {
    val eyes by animateFloatAsState(if (mood == Mood.LISTENING) 1.25f else 1f, tween(220), label = "eyes")
    val look = remember { Animatable(0f) }
    LaunchedEffect(mood) {
        if (mood == Mood.THINKING) {
            look.animateTo(-9f, tween(300))
            look.animateTo(9f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse))
        } else look.animateTo(0f, tween(200))
    }
    /** 테두리에만 비치는 색. 얼굴 그림(ville_body)의 가운데 세로줄에서 땄다. 위에서 아래로 0~1. 그릴 때마다 몸 높이에 맞춰 늘인다. */
    val shade = remember {
        LinearGradient(0f, 0f, 0f, 1f,
            intArrayOf(0xFFF2F2F1.toInt(), 0xFFF7F7F6.toInt(), 0xFFEAEAE9.toInt(), 0xFFC4D4DE.toInt(), 0xFFB7C9D5.toInt()),
            floatArrayOf(0f, 0.14f, 0.5f, 0.86f, 1f), Shader.TileMode.CLAMP)
    }
    val body = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = shade } }
    val fit = remember { Matrix() }
    val path = remember { Path() }
    val belly = remember { Path() }
    val whole = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val s = bar.shapeAt(stretch.value, stretch.velocity, swell.value)
        path.trace(s)
        val more = drop.value.coerceAtLeast(0f)
        val waist = StretchBar.waist(more, drop.velocity, density)
        belly.rewind()
        if (more > 0.5f) belly.addBelly(s, if (down) more else -more, waist)
        val top = s.head.y - s.head.r - if (down) 0f else more
        val left = minOf(s.head.x - s.head.r, s.tail.x - s.tail.r)
        val right = maxOf(s.head.x + s.head.r, s.tail.x + s.tail.r)
        fit.setScale(1f, 2 * s.head.r + more)
        fit.postTranslate(0f, top)
        shade.setLocalMatrix(fit)
        body.shader = shade
        drawIntoCanvas {
            val n = it.nativeCanvas
            // 귀는 몸의 양 끝에 하나씩 붙어 있어, 몸이 늘어나면 꼬리 쪽 귀가 끌려간다.
            for (end in listOf(s.head, s.tail)) {
                val leftEar = (end === s.head) != bar.faceOnRight
                val side = end.r / VilleFaceArt.RADIUS
                // 위로 늘어나면 귀도 위로 올라간다.
                n.withTranslation(end.x - side / 2, end.y - side * VilleFaceArt.CENTER_Y - if (down) 0f else more) { VilleFaceArt.ears(this, side, leftEar, !leftEar) }
            }
            whole.rewind()
            // 모두 같은 방향으로 돌려 겹친다. Path.op은 늘어나기 시작하는 모양에서 가끔 몸을 통째로 빠뜨린다.
            val cw = s.tail.x >= s.head.x
            whole.addCircle(s.head.x, s.head.y, s.head.r, if (cw) Path.Direction.CW else Path.Direction.CCW)
            whole.addPath(path)
            if (more > 0.5f) {
                // 배는 좌우가 같아서 뒤집으면 도는 방향만 바뀐다.
                if (cw == down) belly.transform(Matrix().apply { setScale(-1f, 1f, (left + right) / 2, 0f) })
                whole.addPath(belly)
            }
            n.drawPath(whole, body) // 매끈한 테두리. 안쪽은 아래에서 얼굴과 같은 재질로 덮는다.
            n.withClip(whole) {
                VilleFaceArt.body(this, RectF(left, top, right, top + 2 * s.head.r + more), s.head.r)
                VilleFaceArt.screen(
                    this, bar.screenAt(s, stretch.value, more, down, waist), s.head.x, s.head.y, s.head.r, stretch.value,
                    swap = maxOf(swell.value, stretch.value / 0.03f).coerceIn(0f, 1f), eyes, look.value,
                )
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

/** 바에서 위나 아래([more]의 부호)로 늘어난 배. 늘어나는 동안 옆구리가 [waist]만큼 들어간다. */
private fun Path.addBelly(s: StretchShape, more: Float, waist: Float) {
    val r = s.head.r
    val left = minOf(s.head.x - r, s.tail.x - s.tail.r)
    val right = maxOf(s.head.x + r, s.tail.x + s.tail.r)
    val y0 = s.head.y
    val y1 = y0 + more // 둥근 모서리가 시작하는 곳
    val mid = (y0 + y1) / 2
    val step = more / 4
    val down = more > 0
    moveTo(left, y0)
    cubicTo(left, y0 + step, left + waist, mid - step, left + waist, mid)
    cubicTo(left + waist, mid + step, left, y1 - step, left, y1)
    arcTo(RectF(left, y1 - r, left + 2 * r, y1 + r), 180f, if (down) -90f else 90f)
    lineTo(right - r, if (down) y1 + r else y1 - r)
    arcTo(RectF(right - 2 * r, y1 - r, right, y1 + r), if (down) 90f else -90f, if (down) -90f else 90f)
    cubicTo(right, y1 - step, right - waist, mid + step, right - waist, mid)
    cubicTo(right - waist, mid - step, right, y0 + step, right, y0)
    close()
}
