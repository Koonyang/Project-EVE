package dev.eve.assistant.widget

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.perk.BarcodeImage
import dev.eve.assistant.ui.EveColors
import eve.core.ConfirmRequest
import eve.core.calendar.CalChange
import eve.core.calendar.PendingCalOp
import eve.core.card.BarCard
import eve.core.card.BarRow
import eve.core.perk.Barcode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 바가 한 번 더 늘어나 그 안에 보여 주는 것. */
sealed interface BarPanel {
    /** 사용자가 닫거나 답할 때까지 남는지. */
    val stays: Boolean get() = false
    /** 보는 데 걸리는 시간을 재는 글. */
    val text: String get() = ""

    data class Ask(val req: ConfirmRequest) : BarPanel { override val stays get() = true }
    data class CalendarAsk(val op: PendingCalOp) : BarPanel { override val stays get() = true }
    data class CalendarDone(val changes: List<CalChange>) : BarPanel { override val text get() = changes.joinToString(" ") { it.summary } }
    data class Code(val id: String, val name: String, val code: Barcode) : BarPanel { override val stays get() = true }
    data class Info(val card: BarCard) : BarPanel { override val text get() = card.text }
    data class Long(override val text: String) : BarPanel
}

/** 검은 화면 위의 글자색. */
private val Ink = EveColors.Text
private val Faint = Color(0xFFA6A6A6)

@Composable
internal fun PanelContent(app: EveApp, panel: BarPanel, onBigBarcode: (String) -> Unit, onSeen: (List<CalChange>) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    when (panel) {
        is BarPanel.Ask -> Asking(panel.req.title, panel.req.detail) {
            InkButton("취소", false) { app.controller.gate.answer(false) }
            InkButton("실행", true) { app.controller.gate.answer(true) }
        }
        is BarPanel.CalendarAsk -> Asking("확인이 필요한 일정 변경", panel.op.summary + "\n참석자에게 알림이 갈 수 있어요") {
            InkButton("취소", false) { app.calendarActions.dropPending(panel.op) }
            InkButton("처리", true) {
                // 바가 먼저 닫혀도 끝까지 한다.
                app.scope.launch { VilleCards.result(ctx, withContext(Dispatchers.IO) { app.calendarActions.applyPending(panel.op) }) }
            }
        }
        is BarPanel.CalendarDone -> Asking("빌레가 바꾼 일정", panel.changes.joinToString("\n") { it.summary }) {
            InkButton("되돌리기", false) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { app.calendarActions.undo(panel.changes.last().at) }
                    VilleCards.result(ctx, if (ok) "일정을 되돌렸어요" else "일정을 되돌리지 못했어요")
                }
            }
            InkButton("확인", true) {
                app.settings.calendarSeenAt = System.currentTimeMillis()
                onSeen(panel.changes)
            }
        }
        is BarPanel.Code -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White)
                .clickable(onClickLabel = "크게 보기") { onBigBarcode(panel.id) }.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BarcodeImage(panel.code, Modifier.fillMaxWidth().height(if (panel.code.flat) 92.dp else 168.dp))
            Text(panel.code.label ?: "누르면 크게 보여요", Modifier.padding(top = 8.dp), color = Color.Black, style = MaterialTheme.typography.bodyMedium.copy(shadow = null))
        }
        is BarPanel.Info -> Column(
            (panel.card.link?.let { url -> Modifier.clickable(onClickLabel = "사이트 열기") { openLink(ctx, url) } } ?: Modifier).padding(horizontal = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(panel.card.label, color = Faint, style = MaterialTheme.typography.bodyMedium)
            panel.card.big?.let { Text(it, color = Ink, style = MaterialTheme.typography.titleLarge) }
            val marked = panel.card.rows.any { it.mark != null }
            panel.card.rows.forEach { if (marked) MarkedRow(app, it) else InfoRow(it) }
        }
        is BarPanel.Long -> Text(panel.text, Modifier.padding(horizontal = 6.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun openLink(ctx: Context, url: String) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (e: ActivityNotFoundException) { VilleCards.result(ctx, "열 수 있는 앱이 없어요") }
}

@Composable
private fun InfoRow(r: BarRow) = Column(Modifier.padding(vertical = 2.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(r.text, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.bodyMedium)
        r.side?.let { Text(it, color = Faint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End) }
    }
    r.share?.let {
        Box(Modifier.padding(top = 3.dp).fillMaxWidth(it.coerceIn(0.02f, 1f)).height(5.dp).background(Ink, RoundedCornerShape(3.dp)))
    }
}

/** 그림이 있는 카드의 한 줄. 그림이 없는 줄도 글은 나란히 선다. */
@Composable
private fun MarkedRow(app: EveApp, r: BarRow) = Row(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val sky = r.mark != null && r.share == null && r.mark !in LISTS
    Box(Modifier.width(MARK_DP.dp), contentAlignment = Alignment.Center) { r.mark?.let { RowMark(app, it) } }
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(r.text, Modifier.weight(1f).alignByBaseline(), color = Ink, style = if (sky) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium)
            r.side?.let { side ->
                if (r.share == null) Text(side, Modifier.alignByBaseline(), color = Faint, style = MaterialTheme.typography.bodyMedium)
                else Text(buildAnnotatedString {
                    withStyle(SpanStyle(Ink, 18.sp, FontWeight.SemiBold)) { append(side.substringBefore('/')) }
                    append("/" + side.substringAfter('/'))
                }, Modifier.alignByBaseline(), color = Faint, style = MaterialTheme.typography.bodySmall)
            }
        }
        r.share?.let { Gauge(it) }
        r.note?.let { Text(it, color = Faint, style = MaterialTheme.typography.bodySmall) }
    }
}

/** 처음 보일 때 차오르는 게이지. */
@Composable
private fun Gauge(share: Float) {
    val fill = remember { Animatable(0f) }
    LaunchedEffect(share) { fill.animateTo(share, tween(600)) }
    Canvas(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(8.dp)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(Color(0xFF3A434D), cornerRadius = round)
        if (share > 0) drawRoundRect(EveColors.Accent, size = Size((size.width * fill.value).coerceAtLeast(size.height), size.height), cornerRadius = round)
    }
}

@Composable
private fun Asking(title: String, detail: String, buttons: @Composable () -> Unit) = Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, color = Ink, style = MaterialTheme.typography.titleSmall)
    Text(detail, color = Faint, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { buttons() }
}

/** 검은 화면 위의 버튼. 주 버튼은 밝은 면. */
@Composable
private fun InkButton(label: String, main: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.heightIn(min = 48.dp).clip(shape)
            .then(if (main) Modifier.background(Ink) else Modifier.border(1.dp, Faint, shape))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (main) Color.Black else Ink, style = MaterialTheme.typography.labelLarge) }
}
