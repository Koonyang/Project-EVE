package dev.eve.assistant.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.eve.assistant.EveApp
import dev.eve.assistant.data.CompareStore
import eve.core.compare.Ahead
import eve.core.compare.CompareMeter
import eve.core.compare.CompareReport
import eve.core.compare.CompareText
import eve.core.compare.Fact
import eve.core.compare.MeterCell
import eve.core.compare.Source
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WHEN = DateTimeFormatter.ofPattern("M월 d일 HH:mm")
private fun whenText(at: Long) = WHEN.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

/** 비교 레포트 목록. 누르면 그 레포트를 연다. */
@Composable
fun CompareScreen(app: EveApp, modifier: Modifier = Modifier) {
    val book by app.compare.store.book.collectAsState()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val reports = book.reports
    val report = reports.find { it.id == opened }
    BackHandler(enabled = report != null) { opened = null }
    if (report != null) return CompareReportView(app, report, onDeleted = { opened = null }, modifier)
    Column(modifier) {
        LostReports(app.compare.store)
        if (reports.isEmpty()) Text("아직 비교한 것이 없어요. \"에어팟이랑 버즈 비교해 줘\"라고 해 보세요.")
        else LazyColumn {
            items(reports, key = { it.id }) { r ->
                Column(Modifier.fillMaxWidth().clickable { opened = r.id }.padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(faceOff(r), style = MaterialTheme.typography.titleMedium)
                    Text(r.conclusion, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(whenText(r.createdAt), style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                }
                HorizontalDivider(color = EveColors.Line)
            }
        }
    }
}

/** 깨진 파일을 치워 뒀을 때만 보인다. */
@Composable
internal fun LostReports(store: CompareStore) {
    val lost by store.lost.collectAsState()
    val scope = rememberCoroutineScope()
    if (!lost) return
    Text("지난 레포트 파일이 깨져서 백업을 멈췄어요. 엑시옴의 백업에서 되돌리거나 새로 시작해 주세요.", color = MaterialTheme.colorScheme.error)
    TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { store.startOver() } } }) { Text("새로 시작") }
}

/** 두 대상의 색. 왼쪽은 흰색, 오른쪽은 하늘색으로 레포트 끝까지 간다. */
private val SideA = EveColors.Text
private val SideB = EveColors.Accent

private fun faceOff(r: CompareReport) = buildAnnotatedString {
    withStyle(SpanStyle(color = SideA)) { append(r.a.name) }
    withStyle(SpanStyle(color = EveColors.SubText, fontWeight = FontWeight.Normal)) { append(" vs ") }
    withStyle(SpanStyle(color = SideB)) { append(r.b.name) }
}

/** 글 뒤에 출처 번호를 작고 흐리게. */
private fun cited(text: String, sources: List<Int>) = buildAnnotatedString {
    append(text)
    withStyle(SpanStyle(color = EveColors.SubText, fontSize = 11.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp)) { append(CompareText.marks(sources)) }
}

/** 레포트 하나: 두 이름 → 맞대결 막대 → 결론 → 기준·장단점 → 가게별 가격 → 문단 → 출처. */
@Composable
fun CompareReportView(app: EveApp, r: CompareReport, onDeleted: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(36.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(r.a.name, Modifier.weight(1f).semantics { heading() }, color = SideA, style = MaterialTheme.typography.titleLarge)
                Text(r.b.name, Modifier.weight(1f).semantics { heading() }, color = SideB, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.End)
            }
            CompareText.meters(r).forEach { Meter(it) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(r.conclusion, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 31.sp, lineBreak = LineBreak.Paragraph))
            Text("${whenText(r.createdAt)}에 확인", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            if (r.partial) Text("일부만 확인했어요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        r.focus.forEach { f -> Facts(f, listOfNotNull(r.a.criteria[f]), listOfNotNull(r.b.criteria[f])) }
        Facts("장점", r.a.pros, r.b.pros)
        Facts("단점", r.a.cons, r.b.cons)
        if (r.product && (r.a.prices + r.b.prices).isNotEmpty()) Part("사이트별 가격") {
            for ((side, color) in listOf(r.a to SideA, r.b to SideB)) CompareText.sitePrices(r, side).forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(color, CircleShape).semantics { contentDescription = side.name })
                    Text(p.site, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(cited(p.price, listOf(p.source)), fontWeight = FontWeight.SemiBold)
                }
            }
            Text(CompareText.PRICE_NOTE, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        r.sections.forEach { s ->
            Part(s.title) { Text(cited(s.text, s.sources), style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 27.sp, lineBreak = LineBreak.Paragraph)) }
        }
        Part("출처") {
            r.sources.forEach { s ->
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "열기") { openSource(ctx, s) }.padding(vertical = 8.dp)) {
                    Text("${s.n} ${s.title}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(CompareText.site(s).ifEmpty { null }, s.published).joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                }
            }
        }
        EveOutlineButton(onClick = { error = null; deleting = true }, Modifier.fillMaxWidth()) { Text("삭제") }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("이 레포트를 지울까요?") },
        text = error?.let { { Text(it) } },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { app.compare.delete(r.id) } }
                        .onSuccess { deleting = false; onDeleted() }.onFailure { error = "지우지 못했어요." }
                }
            }) { Text("지우기") }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("취소") } },
    )
}

@Composable
private fun Part(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    content()
}

/** 가운데에서 양쪽으로 뻗는 막대. 나은 쪽만 진하다. */
@Composable
private fun Meter(m: CompareMeter) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        MeterValue(m.a, SideA, m.ahead != Ahead.B, TextAlign.Start, Modifier.weight(1f))
        Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(m.label, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            m.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText) }
        }
        MeterValue(m.b, SideB, m.ahead != Ahead.A, TextAlign.End, Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Bar(m.a?.fill, SideA, m.ahead != Ahead.B, Alignment.CenterEnd, Modifier.weight(1f))
        Bar(m.b?.fill, SideB, m.ahead != Ahead.A, Alignment.CenterStart, Modifier.weight(1f))
    }
}

@Composable
private fun MeterValue(c: MeterCell?, color: Color, strong: Boolean, align: TextAlign, modifier: Modifier) = Column(modifier) {
    if (c == null) {
        Text(CompareText.UNKNOWN, Modifier.fillMaxWidth(), color = EveColors.SubText, textAlign = align)
        return@Column
    }
    Text(cited(c.text, c.sources), Modifier.fillMaxWidth(), color = if (strong) color else EveColors.SubText, textAlign = align,
        fontSize = 20.sp, lineHeight = 26.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal, letterSpacing = (-0.4).sp)
    c.sub?.let { Text(it, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = EveColors.SubText, textAlign = align) }
}

@Composable
private fun Bar(fill: Float?, color: Color, strong: Boolean, from: Alignment, modifier: Modifier) =
    Box(modifier.height(8.dp).background(EveColors.Muted, RoundedCornerShape(2.dp)), contentAlignment = from) {
        if (fill != null) Box(Modifier.fillMaxWidth(fill.coerceIn(0.02f, 1f)).fillMaxHeight().background(color.copy(alpha = if (strong) 1f else 0.3f), RoundedCornerShape(2.dp)))
    }

/** 말로 된 비교. 색 줄이 어느 쪽인지 알려 준다. */
@Composable
private fun Facts(title: String, a: List<Fact>, b: List<Fact>) = Part(title) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        for ((facts, color) in listOf(a to SideA, b to SideB)) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(if (facts.isEmpty()) EveColors.Line else color))
            if (facts.isEmpty()) Text(CompareText.UNKNOWN, color = EveColors.SubText)
            facts.forEach { Text(cited(it.text, listOf(it.source)), style = LocalTextStyle.current.copy(lineBreak = LineBreak.Paragraph)) }
        }
    }
}

/** 웹 주소만 연다. 검색 결과에 섞인 다른 앱 주소는 열지 않는다. */
private fun openSource(ctx: Context, s: Source) {
    val uri = Uri.parse(s.url)
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        android.widget.Toast.makeText(ctx, "열 수 있는 앱이 없어요.", android.widget.Toast.LENGTH_SHORT).show()
    }
}
