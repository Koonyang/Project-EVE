package dev.eve.assistant.ui

import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.gauge.GaugeActivity
import dev.eve.assistant.gauge.Heading
import dev.eve.assistant.gauge.gravity
import dev.eve.assistant.gauge.hasCompass
import dev.eve.assistant.gauge.headings
import eve.core.gauge.Compass
import eve.core.gauge.CountOp
import eve.core.gauge.Direction
import eve.core.gauge.GaugeKind
import eve.core.gauge.GaugeText
import eve.core.gauge.Ruler
import eve.core.gauge.Tilt
import kotlin.math.abs
import kotlin.math.roundToInt

/** 설정의 '도구': 네 화면을 여는 버튼. */
@Composable
fun GaugeMenu(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("\"북쪽 어디야?\", \"수평기 켜 줘\", \"계수기 하나 추가\", \"자 켜 줘\"처럼 말해도 돼요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        GaugeKind.entries.forEach { k -> EveOutlineButton({ ctx.startActivity(GaugeActivity.intent(ctx, k)) }, Modifier.fillMaxWidth()) { Text(k.label) } }
    }
}

@Composable
fun GaugeScreen(s: SecureSettings, kind: GaugeKind, onKind: (GaugeKind) -> Unit, onCount: (CountOp, Int) -> Unit, onClose: () -> Unit) {
    Surface(Modifier.fillMaxSize().background(EveBgBrush), color = Color.Transparent, contentColor = EveColors.Text) {
        Column(Modifier.safeDrawingPadding()) {
            SubTopBar(kind.label, onClose)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (kind) {
                    GaugeKind.COMPASS -> CompassView()
                    GaugeKind.LEVEL -> LevelView()
                    GaugeKind.COUNTER -> CounterView(onCount)
                    GaugeKind.RULER -> RulerView(s)
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GaugeKind.entries.forEach { k ->
                    val on = k == kind
                    Box(
                        Modifier.weight(1f).clip(CircleShape).background(if (on) EveColors.Text else EveColors.Card)
                            .selectable(on, role = Role.Tab) { onKind(k) }.padding(vertical = 14.dp),
                        Alignment.Center,
                    ) { Text(k.label, color = if (on) EveColors.Bg else EveColors.Text, maxLines = 1) }
                }
            }
        }
    }
}

/** 화면이 보이는 동안만 센서를 듣는다. */
@Composable
private fun WhileVisible(listen: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { listen() } }
}

@Composable
private fun CompassView() {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf<Heading?>(null) }
    var needle by remember { mutableStateOf<Double?>(null) }
    WhileVisible { headings(ctx).collect { now = it; needle = Compass.smooth(needle, it.degrees) } }
    val measurer = rememberTextMeasurer()
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (!remember { hasCompass(ctx) }) { Text(GaugeText.NO_SENSOR); return@Column }
        val h = needle
        Text(if (h == null) "재는 중…" else "${Direction.near(h).label} ${h.roundToInt() % 360}°", fontSize = 34.sp)
        Canvas(Modifier.size(300.dp)) {
            val r = size.minDimension / 2
            rotate(-(h ?: 0.0).toFloat()) {
                for (d in 0 until 360 step 15) rotate(d.toFloat()) {
                    drawLine(if (d == 0) EveColors.Accent else EveColors.SubText, Offset(center.x, center.y - r), Offset(center.x, center.y - r + (if (d % 45 == 0) 18 else 9).dp.toPx()), (if (d % 90 == 0) 3 else 1).dp.toPx())
                }
                listOf("북", "동", "남", "서").forEachIndexed { i, t ->
                    rotate(i * 90f) {
                        val l = measurer.measure(t, TextStyle(color = if (i == 0) EveColors.Accent else EveColors.Text, fontSize = 22.sp))
                        drawText(l, topLeft = Offset(center.x - l.size.width / 2f, center.y - r + 24.dp.toPx()))
                    }
                }
            }
            // 늘 위를 가리키는 표시: 폰이 보는 쪽
            val p = Path().apply { moveTo(center.x, center.y - 40.dp.toPx()); lineTo(center.x + 14.dp.toPx(), center.y + 20.dp.toPx()); lineTo(center.x, center.y + 8.dp.toPx()); lineTo(center.x - 14.dp.toPx(), center.y + 20.dp.toPx()); close() }
            drawPath(p, EveColors.Text)
        }
        val note = when {
            now == null -> ""
            now?.sure == false -> "정확도가 낮아요. 자석 케이스를 빼고 폰을 8자로 흔들어 주세요."
            now?.trueNorth == false -> "자석이 가리키는 북쪽 기준이에요."
            else -> "눕히면 폰 위쪽, 세우면 카메라가 보는 쪽이에요."
        }
        Text(note, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
    }
}

@Composable
private fun LevelView() {
    val ctx = LocalContext.current
    var raw by remember { mutableStateOf<Tilt?>(null) }
    var zero by remember { mutableStateOf<Tilt?>(null) }
    WhileVisible {
        var g: FloatArray? = null
        gravity(ctx).collect { v ->
            val s = g?.let { o -> FloatArray(3) { o[it] + (v[it] - o[it]) * 0.15f } } ?: v
            g = s
            raw = Tilt.of(s[0].toDouble(), s[1].toDouble(), s[2].toDouble())
        }
    }
    val t = raw?.minus(zero)
    val level = t?.level == true
    LaunchedEffect(level) { if (level) runCatching { ctx.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)) } }
    val color = if (level) EveColors.Accent else EveColors.Text
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(if (t == null) "재는 중…" else if (level) "수평이에요" else "%.1f°".format(t.most), fontSize = 34.sp, color = color)
        Canvas(Modifier.size(280.dp)) {
            val r = size.minDimension / 2
            val line = Stroke(2.dp.toPx())
            if (t == null || t.flat) {
                drawCircle(EveColors.ControlLine, r, style = line)
                drawCircle(color, 30.dp.toPx(), style = line)
                // 거품은 높은 쪽으로 간다. 15도에서 끝에 닿는다.
                val reach = r - 24.dp.toPx()
                var dx = ((t?.x ?: 0.0) / 15).toFloat(); var dy = (-(t?.y ?: 0.0) / 15).toFloat()
                val len = kotlin.math.hypot(dx, dy)
                if (len > 1) { dx /= len; dy /= len }
                drawCircle(color, 24.dp.toPx(), Offset(center.x + dx * reach, center.y + dy * reach))
            } else {
                rotate(t.side * 90f) { drawLine(EveColors.ControlLine, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx()) }
                rotate(t.side * 90f + t.x.toFloat()) { drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), 5.dp.toPx()) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EveOutlineButton({ zero = raw }, enabled = raw != null) { Text("지금을 0으로") }
            if (zero != null) EveOutlineButton({ zero = null }) { Text("되돌리기") }
        }
        Text("눕히면 면, 세우면 모서리를 재요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
    }
}

@Composable
private fun CounterView(onCount: (CountOp, Int) -> Unit) {
    val n by GaugeActivity.counted.collectAsState()
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth().clickable(onClickLabel = "하나 더하기") { onCount(CountOp.ADD, 1) }, Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$n", fontSize = 96.sp)
                Text("화면을 누르거나 볼륨 키로 세세요", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            }
        }
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EveOutlineButton({ onCount(CountOp.ADD, -1) }) { Text("하나 빼기") }
            EveOutlineButton({ onCount(CountOp.RESET, 0) }) { Text("0으로") }
        }
    }
}

@Composable
private fun RulerView(s: SecureSettings) {
    val dpi = LocalContext.current.resources.displayMetrics.ydpi
    var scale by remember { mutableFloatStateOf(s.rulerScale) }
    var fitting by remember { mutableStateOf(false) }
    var mark by remember { mutableFloatStateOf(-1f) }
    val ruler = Ruler(dpi, scale)
    val measurer = rememberTextMeasurer()
    Row(Modifier.fillMaxSize()) {
        val top = 12.dp
        Canvas(
            Modifier.weight(1f).fillMaxSize().semantics { contentDescription = "자" }
                .pointerInput(Unit) { detectVerticalDragGestures(onDragStart = { mark = it.y }) { c, _ -> mark = c.position.y } },
        ) {
            val y0 = top.toPx()
            if (fitting) {
                drawRect(EveColors.Accent, Offset(0f, y0), Size(minOf(size.width, 53.98f * ruler.pxPerMm), Ruler.CARD_MM * ruler.pxPerMm), style = Stroke(2.dp.toPx()))
                return@Canvas
            }
            var mm = 0
            while (y0 + mm * ruler.pxPerMm <= size.height) {
                val y = y0 + mm * ruler.pxPerMm
                val len = when { mm % 10 == 0 -> 36.dp; mm % 5 == 0 -> 26.dp; else -> 16.dp }.toPx()
                drawLine(EveColors.Text, Offset(0f, y), Offset(len, y), 1.dp.toPx())
                if (mm % 10 == 0) measurer.measure("${mm / 10}", TextStyle(color = EveColors.Text, fontSize = 14.sp)).let { drawText(it, topLeft = Offset(len + 6.dp.toPx(), (y - it.size.height / 2f).coerceAtLeast(0f))) }
                mm++
            }
            val at = (if (mark < 0) y0 + 50 * ruler.pxPerMm else mark).coerceIn(y0, size.height)
            drawLine(EveColors.Accent, Offset(0f, at), Offset(size.width, at), 2.dp.toPx())
            measurer.measure(Ruler.text(ruler.mm(at - y0)), TextStyle(color = EveColors.Accent, fontSize = 26.sp)).let {
                val above = at - it.size.height - 4.dp.toPx()
                drawText(it, topLeft = Offset(size.width - it.size.width, if (above < 0) at + 4.dp.toPx() else above))
            }
        }
        Column(Modifier.weight(0.7f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val small = MaterialTheme.typography.bodySmall
            if (fitting) {
                Text("신용카드를 세로로 파란 칸 위쪽에 맞추고, 아래쪽이 딱 맞을 때까지 움직이세요.", style = small)
                Slider(scale, { scale = it }, valueRange = Ruler.SCALES)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    fun nudge(d: Float) { scale = (scale + d).coerceIn(Ruler.SCALES) }
                    EveOutlineButton({ nudge(-0.002f) }, Modifier.weight(1f)) { Text("−") }
                    EveOutlineButton({ nudge(0.002f) }, Modifier.weight(1f)) { Text("+") }
                }
                EveButton({ s.rulerScale = scale; fitting = false }, Modifier.fillMaxWidth()) { Text("저장") }
            } else {
                Text("맨 위 0에 물건 끝을 맞추고 파란 선을 끌어 재세요.", style = small, color = EveColors.SubText)
                if (abs(s.rulerScale - 1f) < 1e-6f) Text("폰마다 조금 달라요. 처음 한 번 신용카드로 맞춰 주세요.", style = small)
                EveOutlineButton({ fitting = true }, Modifier.fillMaxWidth()) { Text("맞추기") }
            }
        }
    }
}
