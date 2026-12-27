package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import dev.eve.assistant.axiom.scheduleAxiomSync
import eve.core.axiom.AxiomFeature
import eve.core.axiom.AxiomHealth
import eve.core.axiom.AxiomMode
import eve.core.axiom.CircuitBreaker
import eve.core.axiom.healthAfterWaking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private val featureLabel = mapOf(
    AxiomFeature.ROUTINE_SUGGEST to "루틴 제안",
    AxiomFeature.MEMORY_TIDY to "기억 정리",
    AxiomFeature.DATA_QUERY to "데이터 질문",
    AxiomFeature.BACKUP to "기억 백업",
)
private val modeLabel = mapOf(AxiomMode.OFF to "끄기", AxiomMode.ASSIST to "보조", AxiomMode.PRIMARY to "주력")

/** 엑시옴(분석 서버) 연결. 없어도 빌레의 다른 기능은 그대로 돌아간다. */
@Composable
fun AxiomSettings(app: EveApp, modifier: Modifier = Modifier) {
    val settings = app.settings
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(settings.axiomUrl) }
    var key by remember { mutableStateOf(settings.axiomKey) }
    var health by remember { mutableStateOf<AxiomHealth?>(null) }
    var testMsg by remember { mutableStateOf<String?>(null) }
    var modes by remember { mutableStateOf(AxiomFeature.entries.associateWith { settings.axiomMode(it) }) }
    var usageLog by remember { mutableStateOf(settings.usageLogEnabled) }
    var confirmDelete by remember { mutableStateOf(false) }
    val status by app.axiom.status.collectAsState()

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("엑시옴은 무거운 분석과 백업을 맡는 보조 서버예요. 꺼져 있거나 연결이 안 돼도 대화·루틴·기억·계산은 그대로 동작해요. 보조 단계의 결과는 제안으로만 오고, 승인해야 반영돼요.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("MCP 주소 (예: https://…/mcp)") }, singleLine = true)
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("빌레 전용 키") }, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                settings.axiomUrl = url; settings.axiomKey = key
                scheduleAxiomSync(ctx, settings.axiomConfigured)
                testMsg = "저장했어요."
            }) { Text("저장") }
            OutlinedButton(onClick = {
                settings.axiomUrl = url; settings.axiomKey = key
                scheduleAxiomSync(ctx, settings.axiomConfigured)
                app.axiom.resetBreaker()
                scope.launch {
                    testMsg = "확인 중… (서버가 자고 있으면 1분쯤 걸려요)"
                    testMsg = runCatching { app.axiom.client.healthAfterWaking() }.fold(
                        { h -> health = h; if (settings.axiomConfigured) "연결됨 (버전 ${h.version})" else "주소와 키를 입력해 주세요." },
                        { e -> health = null; "연결 안 됨: ${e.message}" },
                    )
                }
            }) { Text("연결 테스트") }
        }
        testMsg?.let { Text(it) }
        val breaker = (app.axiom.client as? CircuitBreaker)?.state
        val fmt = SimpleDateFormat("M/d HH:mm", Locale.KOREA)
        Text(
            "상태: " + when {
                !settings.axiomConfigured -> "꺼짐"
                breaker == CircuitBreaker.State.OPEN -> "잠시 차단됨(연속 실패)"
                health != null -> "연결됨"
                else -> "확인 안 됨"
            } + " · 마지막 동기화: " + (status.lastSyncAt?.let { fmt.format(Date(it)) } ?: "없음"),
            style = MaterialTheme.typography.bodySmall,
        )

        Text("기능별 사용 단계", style = MaterialTheme.typography.titleSmall)
        Text("보조: 백그라운드로만 쓰고 결과는 제안으로. 주력: 엑시옴 결과를 우선 쓰고, 안 되면 폰에서 처리.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        AxiomFeature.entries.forEach { f ->
            val supported = health?.let { f.wire in it.features }
            Column {
                Text(featureLabel.getValue(f) + if (supported == false) " (서버 미지원)" else "")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AxiomMode.entries.forEach { m ->
                        FilterChip(
                            selected = modes[f] == m,
                            enabled = supported != false || m == AxiomMode.OFF,
                            onClick = { settings.setAxiomMode(f, m); modes = modes + (f to m) },
                            label = { Text(modeLabel.getValue(m)) },
                        )
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("사용 기록 보내기")
                Text("루틴 제안에 써요. 어떤 기능을 언제 썼는지만 보내요. 대화 내용·연락처·문자는 안 보내요.",
                    style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            }
            Switch(usageLog, { usageLog = it; settings.usageLogEnabled = it; if (!it) { app.axiom.clearUsage(); app.axiom.dropQueued(AxiomFeature.ROUTINE_SUGGEST.wire) } })
        }

        OutlinedButton(onClick = { confirmDelete = true }, enabled = settings.axiomConfigured, modifier = Modifier.fillMaxWidth()) {
            Text("서버에 있는 내 데이터 지우기")
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("서버 데이터 지우기") },
            text = { Text("엑시옴에 올라간 기억 백업과 사용 기록을 모두 지워요. 폰에 있는 기억은 그대로예요.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        testMsg = runCatching { app.axiom.client.deleteAll() }.fold({ "서버 데이터를 지웠어요." }, { "지우지 못했어요: ${it.message}" })
                    }
                }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}
