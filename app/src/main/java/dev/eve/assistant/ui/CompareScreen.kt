package dev.eve.assistant.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import eve.core.compare.CompareReport
import eve.core.compare.CompareText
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
    val reports = book?.reports
    if (reports == null) {
        Text("비교 레포트 파일을 열 수 없어요.", modifier, color = MaterialTheme.colorScheme.error)
        return
    }
    val report = reports.find { it.id == opened }
    BackHandler(enabled = report != null) { opened = null }
    when {
        report != null -> CompareReportView(app, report, onDeleted = { opened = null }, modifier)
        reports.isEmpty() -> Text("아직 비교한 것이 없어요. \"에어팟이랑 버즈 비교해 줘\"라고 해 보세요.", modifier)
        else -> LazyColumn(modifier) {
            items(reports, key = { it.id }) { r ->
                Column(Modifier.fillMaxWidth().clickable { opened = r.id }.padding(vertical = 10.dp)) {
                    Text(CompareText.title(r), style = MaterialTheme.typography.titleSmall)
                    Text(whenText(r.createdAt), style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                }
                HorizontalDivider(color = EveColors.Line)
            }
        }
    }
}

/** 레포트 하나: 결론 → 표 → 가게별 가격 → 문단 → 출처. */
@Composable
fun CompareReportView(app: EveApp, r: CompareReport, onDeleted: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text(CompareText.title(r), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text("${whenText(r.createdAt)}에 확인", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        if (r.partial) Text("일부만 확인했어요.", color = EveColors.SubText)
        Text(r.conclusion, style = MaterialTheme.typography.bodyLarge)
        CompareTable(r)
        if (r.product && (r.a.prices + r.b.prices).isNotEmpty()) Part("사이트별 가격") {
            for (side in listOf(r.a, r.b)) {
                if (side.prices.isEmpty()) continue
                Text("${side.name}의 가격", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                CompareText.sitePrices(r, side).forEach { Text(it.marked) }
            }
            Text(CompareText.PRICE_NOTE, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        r.sections.forEach { s -> Part(s.title) { Text(s.text + CompareText.marks(s.sources)) } }
        Part("출처") {
            r.sources.forEach { s ->
                Text("[${s.n}] ${s.title}" + s.published?.let { " · $it" }.orEmpty(),
                    Modifier.fillMaxWidth().clickable { openSource(ctx, s) }.padding(vertical = 10.dp), color = EveColors.Accent)
            }
        }
        TextButton(onClick = { error = null; deleting = true }) { Text("삭제") }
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
private fun Part(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    content()
}

/** 줄 이름을 위에 적고 두 값을 나란히. 좁은 화면에서도 칸이 넓다. */
@Composable
private fun CompareTable(r: CompareReport) = Surface(color = EveColors.Card, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (name in listOf(r.a.name, r.b.name)) Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        }
        CompareText.rows(r).forEach { row ->
            HorizontalDivider(color = EveColors.Line)
            Text(row.label, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (cell in listOf(row.a, row.b)) Text(cell.marked, Modifier.weight(1f))
            }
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
