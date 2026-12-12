package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.SecureSettings
import eve.core.PRESETS
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import dev.eve.assistant.wake.currentSsid
import dev.eve.assistant.wake.WakeService
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.OfflineVoice
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(settings: SecureSettings, onSaved: () -> Unit, modifier: Modifier = Modifier) {
    var baseUrl by remember { mutableStateOf(settings.baseUrl) }
    var model by remember { mutableStateOf(settings.model) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var tts by remember { mutableStateOf(settings.ttsEnabled) }
    var voiceMale by remember { mutableStateOf(settings.voiceMale) }
    var name by remember { mutableStateOf(settings.assistantName) }
    var home by remember { mutableStateOf(settings.homeSsid) }
    var wakeTh by remember { mutableStateOf(settings.wakeThreshold) }
    var speakerTh by remember { mutableStateOf(settings.speakerThreshold) }
    var endings by remember { mutableStateOf(settings.styleEndings.joinToString(", ")) }
    var lockRules by remember { mutableStateOf(settings.lockRulesEnabled) }
    var screenAgent by remember { mutableStateOf(settings.screenAgentEnabled) }
    var wake by remember { mutableStateOf(settings.wakeEnabled) }
    var homeMsg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var offlineInstalled by remember { mutableStateOf(OfflineVoice.isInstalled(ctx)) }
    var offlineProgress by remember { mutableStateOf<Int?>(null) }
    var offlineMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("AI 서비스 프리셋")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.forEach { p ->
                OutlinedButton(onClick = {
                    baseUrl = p.baseUrl
                    model = p.defaultModel
                }) { Text(p.name) }
            }
        }
        OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(),
            label = { Text("서버 주소 (Base URL)") }, singleLine = true)
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(),
            label = { Text("모델 이름") }, singleLine = true)
        OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(),
            label = { Text("API 키") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("답변 소리내어 읽기", Modifier.weight(1f))
            Switch(tts, { tts = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("목소리: ${if (voiceMale) "남성" else "여성"}", Modifier.weight(1f))
            Switch(voiceMale, { voiceMale = it })
        }
        Text(
            "인터넷이 될 땐 MS 뉴럴 음성, 안 될 땐 받아 둔 기기 내 AI 음성으로 읽어요. 둘 다 안 되면 폰 기본 음성.",
            style = MaterialTheme.typography.bodySmall,
        )
        when {
            offlineProgress != null -> Text("오프라인 음성 받는 중… ${offlineProgress}%")
            offlineInstalled -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("오프라인 음성: 설치됨", Modifier.weight(1f))
                OutlinedButton(onClick = {
                    OfflineVoice.delete(ctx)
                    offlineInstalled = false
                }) { Text("삭제") }
            }
            else -> OutlinedButton(onClick = {
                offlineProgress = 0
                offlineMsg = null
                scope.launch {
                    offlineMsg = runCatching { OfflineVoice.install(ctx) { offlineProgress = it } }
                        .exceptionOrNull()?.let { "실패: ${it.message}" }
                    offlineProgress = null
                    offlineInstalled = OfflineVoice.isInstalled(ctx)
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("오프라인 음성 받기 (약 130MB, 와이파이 권장)") }
        }
        offlineMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("AI 화면 조작")
                Text("루틴이 없을 때 AI가 화면을 보고 대신 눌러요. 화면 내용이 AI 서버로 전송돼요.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Switch(screenAgent, { screenAgent = it })
        }
        Text("이름 호출·잠금 보안", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
            label = { Text("비서 이름") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("이름 호출 (집 밖 + 화면 꺼짐일 때)", Modifier.weight(1f))
            Switch(wake, { wake = it })
        }
        if (wake && !Enrollment.isComplete(ctx)) Text("먼저 '목소리' 탭에서 목소리를 등록해 주세요.", color = MaterialTheme.colorScheme.error)
        Text("집 와이파이: ${home ?: "등록 안 됨"}")
        OutlinedButton(onClick = {
            val ssid = currentSsid(ctx)
            if (ssid == null) homeMsg = "와이파이 이름을 읽지 못했어요. 와이파이 연결과 위치 권한을 확인해 주세요."
            else { home = ssid; homeMsg = null }
        }, modifier = Modifier.fillMaxWidth()) { Text("지금 연결된 와이파이를 집으로 등록") }
        homeMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("호출 감도 (낮을수록 잘 반응, 오작동 증가): ${"%.2f".format(wakeTh)}")
        Slider(wakeTh, { wakeTh = it }, valueRange = 0.5f..0.95f)
        Text("목소리 인증 기준 (높을수록 엄격): ${"%.2f".format(speakerTh)}")
        Slider(speakerTh, { speakerTh = it }, valueRange = 0.2f..0.8f)
        OutlinedTextField(endings, { endings = it }, Modifier.fillMaxWidth(),
            label = { Text("말투 암호 어미 (쉼표로 구분)") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("잠금 상태 보안 규칙 사용", Modifier.weight(1f))
            Switch(lockRules, { lockRules = it })
        }
        Button(onClick = {
            settings.assistantName = name
            settings.homeSsid = home
            settings.wakeThreshold = wakeTh
            settings.speakerThreshold = speakerTh
            settings.styleEndings = endings.split(',')
            settings.lockRulesEnabled = lockRules
            settings.wakeEnabled = wake
            if (wake) WakeService.start(ctx) else WakeService.stop(ctx)
            settings.baseUrl = baseUrl
            settings.model = model
            settings.apiKey = apiKey
            settings.ttsEnabled = tts
            settings.voiceMale = voiceMale
            settings.screenAgentEnabled = screenAgent
            onSaved()
        }, modifier = Modifier.fillMaxWidth()) { Text("저장") }
    }
}
