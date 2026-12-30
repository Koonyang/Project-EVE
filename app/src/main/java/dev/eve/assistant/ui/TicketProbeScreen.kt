package dev.eve.assistant.ui

import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.eve.assistant.EveApp
import dev.eve.assistant.ticket.PageStatus
import dev.eve.assistant.ticket.readyForTickets
import dev.eve.assistant.ticket.shot
import kotlinx.coroutines.launch

private const val BUS_URL = "https://www.bustago.or.kr/"
private const val KTX_URL = "https://www.korail.com/ticket/search/general"

/** 예매 사이트가 앱 안에서 조회되는지 보는 시험 화면. 표 감시를 만들면 지운다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TicketProbeScreen(app: EveApp, modifier: Modifier = Modifier) {
    val probe = app.ticketProbe
    val lines by probe.lines.collectAsState()
    val left by probe.left.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val client = remember { PageStatus() }
    val web = remember {
        WebView(context).apply { readyForTickets(client); webChromeClient = WebChromeClient(); loadUrl(BUS_URL) }
    }
    var note by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { web.destroy() } }
    BackHandler { if (web.canGoBack()) web.goBack() else note = "왼쪽 위 화살표로 나갈 수 있어요" }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "로그인하지 말고 표를 조회한 뒤, 조회 화면과 결과 화면에서 각각 '화면 저장'을 눌러 주세요. " +
                "'숨은 시험'은 지금 주소를 5분 간격으로 3번, 보이지 않게 열어 봐요. 그동안 폰은 그냥 쓰면 돼요.",
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { web.loadUrl(BUS_URL) }) { Text("버스타고") }
            OutlinedButton(onClick = { web.loadUrl(KTX_URL) }) { Text("코레일") }
            OutlinedButton(onClick = {
                scope.launch { probe.record("화면 저장", web.shot(), client.status, client.error); note = "저장했어요" }
            }) { Text("화면 저장") }
            OutlinedButton(onClick = {
                if (left > 0) probe.stop()
                else web.url?.let { probe.start(it); note = "5분 뒤 시작해요. 나가도 돼요." }
            }) { Text(if (left > 0) "숨은 시험 멈추기 (${left}번 남음)" else "숨은 시험") }
            OutlinedButton(enabled = lines.isNotEmpty(), onClick = {
                scope.launch { note = probe.export()?.let { "다운로드 폴더에 $it 저장" } ?: "파일로 저장하지 못했어요" }
            }) { Text("파일로 저장") }
            OutlinedButton(enabled = lines.isNotEmpty(), onClick = { probe.clear(); note = "기록을 지웠어요" }) { Text("기록 지우기") }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (lines.isNotEmpty()) Text(lines.takeLast(4).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
        AndroidView(factory = { web }, modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds())
    }
}
