package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.SecureSettings
import eve.core.ListenRules
import eve.core.BACKUP_PRESET
import eve.core.PRESETS
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import dev.eve.assistant.wake.currentSsid
import dev.eve.assistant.wake.WakeService
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.OfflineAsr
import dev.eve.assistant.voice.OfflineVoice
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

@Composable
private fun SectionColumn(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

/** 기본 설정: 읽기·음성·화면 조작. */
@Composable
fun BasicSettings(settings: SecureSettings, modifier: Modifier = Modifier) {
    var tts by remember { mutableStateOf(settings.ttsEnabled) }
    var voiceMale by remember { mutableStateOf(settings.voiceMale) }
    var screenAgent by remember { mutableStateOf(settings.screenAgentEnabled) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var offlineInstalled by remember { mutableStateOf(OfflineVoice.isInstalled(ctx)) }
    var offlineProgress by remember { mutableStateOf<Int?>(null) }
    var offlineMsg by remember { mutableStateOf<String?>(null) }
    var recognizer by remember { mutableStateOf(settings.recognizerPackage) }
    val recognizers = remember {
        val pm = ctx.packageManager
        dev.eve.assistant.voice.SpeechInput.installedRecognizers(ctx).map { it.packageName }.distinct().map { pkg ->
            pkg to runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        }
    }
    var asrInstalled by remember { mutableStateOf(OfflineAsr.isInstalled(ctx)) }
    var asrProgress by remember { mutableStateOf<Int?>(null) }
    var asrMsg by remember { mutableStateOf<String?>(null) }

    SectionColumn(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("답변 소리내어 읽기", Modifier.weight(1f))
            Switch(tts, { tts = it; settings.ttsEnabled = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("목소리: ${if (voiceMale) "남성" else "여성"}", Modifier.weight(1f))
            Switch(voiceMale, { voiceMale = it; settings.voiceMale = it })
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
        Text("음성 인식기")
        Text(
            "창을 띄우고 말할 때 쓰는 인식기예요. 자꾸 잘못 알아들으면 바꿔 보세요. 고르면 바로 적용돼요.",
            style = MaterialTheme.typography.bodySmall,
        )
        (listOf("" to "자동") + recognizers).forEach { (pkg, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(
                    selected = recognizer == pkg,
                    onClick = { recognizer = pkg; settings.recognizerPackage = pkg },
                )
                Text(label)
            }
        }
        Text(
            "화면 없이 이름을 불러 말할 때, 받아 둔 기기 내 음성 인식으로 알아들어요. 없으면 구글 음성 인식을 써요.",
            style = MaterialTheme.typography.bodySmall,
        )
        when {
            asrProgress != null -> Text("음성 인식 모델 받는 중… ${asrProgress}%")
            asrInstalled -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("기기 내 음성 인식: 설치됨", Modifier.weight(1f))
                OutlinedButton(onClick = {
                    OfflineAsr.delete(ctx)
                    asrInstalled = false
                }) { Text("삭제") }
            }
            else -> OutlinedButton(onClick = {
                asrProgress = 0
                asrMsg = null
                scope.launch {
                    asrMsg = runCatching { OfflineAsr.install(ctx) { asrProgress = it } }
                        .exceptionOrNull()?.let { "실패: ${it.message}" }
                    asrProgress = null
                    asrInstalled = OfflineAsr.isInstalled(ctx)
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("기기 내 음성 인식 받기 (약 165MB, 와이파이 권장)") }
        }
        asrMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("AI 화면 조작")
                Text("루틴이 없을 때 AI가 화면을 보고 대신 눌러요. 화면 내용이 AI 서버로 전송돼요.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Switch(screenAgent, { screenAgent = it; settings.screenAgentEnabled = it })
        }
    }
}

/** 비서 프리셋: AI 서비스 연결. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresetSettings(settings: SecureSettings, modifier: Modifier = Modifier) {
    val baseUrl = rememberTextEdit(settings.baseUrl)
    val model = rememberTextEdit(settings.model)
    val fallbackModel = rememberTextEdit(settings.fallbackModel)
    val strongModel = rememberTextEdit(settings.strongModel)
    val apiKey = rememberTextEdit(settings.apiKey)
    val spareUrl = rememberTextEdit(settings.spareUrl)
    val spareModel = rememberTextEdit(settings.spareModel)
    val spareKey = rememberTextEdit(settings.spareKey)
    var effort by remember { mutableStateOf(settings.thinkingEffort) }

    SectionColumn(modifier) {
        Text("AI 서비스 프리셋")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.forEach { p ->
                OutlinedButton(onClick = {
                    baseUrl.text = p.baseUrl
                    model.text = p.defaultModel
                }) { Text(p.name) }
            }
        }
        OutlinedTextField(baseUrl.text, { baseUrl.text = it }, Modifier.fillMaxWidth(),
            label = { Text("서버 주소 (Base URL)") }, singleLine = true)
        OutlinedTextField(model.text, { model.text = it }, Modifier.fillMaxWidth(),
            label = { Text("모델 이름") }, singleLine = true)
        OutlinedTextField(fallbackModel.text, { fallbackModel.text = it }, Modifier.fillMaxWidth(),
            label = { Text("예비 모델 (과부하·한도 초과 때, 비우면 안 씀)") }, singleLine = true)
        OutlinedTextField(strongModel.text, { strongModel.text = it }, Modifier.fillMaxWidth(),
            label = { Text("센 모델 (어려운 질문만, 비우면 안 씀)") }, singleLine = true)
        OutlinedTextField(apiKey.text, { apiKey.text = it }, Modifier.fillMaxWidth(),
            label = { Text("API 키") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        Text("예비 서비스 (다른 회사)")
        Text("위의 모델이 모두 바쁘거나 한도를 다 쓰면 여기로 보내요. 그때는 대화 내용이 이 회사로도 가요. 셋 다 채워야 켜지고, 키를 지우면 꺼져요.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            spareUrl.text = BACKUP_PRESET.baseUrl
            spareModel.text = BACKUP_PRESET.defaultModel
        }) { Text("${BACKUP_PRESET.name}로 채우기") }
        OutlinedTextField(spareUrl.text, { spareUrl.text = it }, Modifier.fillMaxWidth(),
            label = { Text("예비 서비스 주소") }, singleLine = true)
        OutlinedTextField(spareModel.text, { spareModel.text = it }, Modifier.fillMaxWidth(),
            label = { Text("예비 서비스 모델") }, singleLine = true)
        OutlinedTextField(spareKey.text, { spareKey.text = it }, Modifier.fillMaxWidth(),
            label = { Text("예비 서비스 API 키") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        SaveButton(baseUrl, model, fallbackModel, strongModel, apiKey, spareUrl, spareModel, spareKey) {
            settings.baseUrl = baseUrl.text; settings.model = model.text; settings.apiKey = apiKey.text
            settings.fallbackModel = fallbackModel.text; settings.strongModel = strongModel.text
            settings.spareUrl = spareUrl.text; settings.spareModel = spareModel.text; settings.spareKey = spareKey.text
            // 모델을 바꿨으면 원래 모델부터 다시 시도
            eve.core.FallbackHold.shared.reset()
            eve.core.FallbackHold.forModel(settings.fallbackModel).reset()
            spareUrl.saved(settings.spareUrl); spareModel.saved(settings.spareModel); spareKey.saved(settings.spareKey)
            baseUrl.saved(settings.baseUrl); model.saved(settings.model); apiKey.saved(settings.apiKey)
            fallbackModel.saved(settings.fallbackModel); strongModel.saved(settings.strongModel)
        }
        Text("생각 강도")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            eve.core.ThinkingEffort.entries.forEach { e ->
                androidx.compose.material3.FilterChip(selected = effort == e, onClick = { effort = e; settings.thinkingEffort = e }, label = { Text(e.label) })
            }
        }
        Text("대화할 때만 써요. 높을수록 똑똑해지지만 느리고 토큰을 더 써요. 지원하지 않는 모델이면 자동으로 빼고 보내요.",
            style = MaterialTheme.typography.bodySmall)
    }
}

/** 호출: 이름·듣는 상황·감도. */
@Composable
fun WakeSettings(settings: SecureSettings, modifier: Modifier = Modifier) {
    val name = rememberTextEdit(settings.assistantName)
    var home by remember { mutableStateOf(settings.homeSsid) }
    var wakeTh by remember { mutableFloatStateOf(settings.wakeThreshold) }
    var wake by remember { mutableStateOf(settings.wakeEnabled) }
    var barge by remember { mutableStateOf(settings.bargeInEnabled) }
    var rules by remember { mutableStateOf(settings.listenRules) }
    var homeMsg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    /** 켜져 있으면 바뀐 설정으로 들을지 다시 판단하게 한다. */
    fun apply() { if (wake) WakeService.start(ctx) }

    SectionColumn(modifier) {
        OutlinedTextField(name.text, { name.text = it }, Modifier.fillMaxWidth(),
            label = { Text("비서 이름") }, singleLine = true)
        SaveButton(name) {
            settings.assistantName = name.text
            name.saved(settings.assistantName)
            apply()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("이름 호출", Modifier.weight(1f))
            Switch(wake, {
                wake = it
                settings.wakeEnabled = it
                if (it) WakeService.start(ctx) else WakeService.stop(ctx)
            })
        }
        if (wake && !Enrollment.isComplete(ctx)) Text("먼저 '보안' 메뉴에서 목소리를 등록해 주세요.", color = MaterialTheme.colorScheme.error)
        if (wake) ListenRulesEditor(rules) {
            if (it != rules) { rules = it; settings.listenRules = it; apply() }
        }
        Text("집 와이파이: ${home ?: "등록 안 됨"}")
        OutlinedButton(onClick = {
            val ssid = currentSsid(ctx)
            if (ssid == null) homeMsg = "와이파이 이름을 읽지 못했어요. 와이파이 연결과 위치 권한을 확인해 주세요."
            else { home = ssid; settings.homeSsid = ssid; homeMsg = null; apply() }
        }, modifier = Modifier.fillMaxWidth()) { Text("지금 연결된 와이파이를 집으로 등록") }
        homeMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("호출 감도 (낮을수록 잘 반응, 오작동 증가): ${"%.2f".format(wakeTh)}")
        Text("숨소리·잡음은 따로 걸러요. 잘 안 들으면 낮추고, 다른 말에 반응하면 높이세요.",
            style = MaterialTheme.typography.bodySmall)
        Slider(wakeTh, { wakeTh = it }, valueRange = 0.5f..0.98f, onValueChangeFinished = { settings.wakeThreshold = wakeTh; apply() })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("말하는 중에 이름을 부르면 멈추고 듣기", Modifier.weight(1f))
            Switch(barge, { barge = it; settings.bargeInEnabled = it })
        }
        Text("“${settings.assistantName}, 그만”이라고 하면 대화를 끝내요. 혼자 말하다 자꾸 멈추면 끄세요.",
            style = MaterialTheme.typography.bodySmall)
    }
}

/** 보안: 인증 기준·말투 암호·잠금 규칙 + 목소리 등록. */
@Composable
fun SecuritySettings(settings: SecureSettings, modifier: Modifier = Modifier) {
    var speakerTh by remember { mutableFloatStateOf(settings.speakerThreshold) }
    val endings = rememberTextEdit(settings.styleEndings.joinToString(", "))
    var lockRules by remember { mutableStateOf(settings.lockRulesEnabled) }

    SectionColumn(modifier) {
        Text("목소리 인증 기준 (높을수록 엄격): ${"%.2f".format(speakerTh)}")
        Slider(speakerTh, { speakerTh = it }, valueRange = 0.2f..0.8f, onValueChangeFinished = { settings.speakerThreshold = speakerTh })
        OutlinedTextField(endings.text, { endings.text = it }, Modifier.fillMaxWidth(),
            label = { Text("말투 암호 어미 (쉼표로 구분)") }, singleLine = true)
        SaveButton(endings) {
            settings.styleEndings = endings.text.split(',')
            endings.saved(settings.styleEndings.joinToString(", "))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("잠금 상태 보안 규칙 사용", Modifier.weight(1f))
            Switch(lockRules, { lockRules = it; settings.lockRulesEnabled = it })
        }
        EnrollScreen(settings, Modifier.padding(top = 12.dp))
    }
}

/** 마이크를 켜고 이름을 듣는 상황 고르기. 하나라도 맞으면 듣는다. */
@Composable
private fun ListenRulesEditor(rules: ListenRules, onChange: (ListenRules) -> Unit) {
    Text("이럴 때 들어요 (하나라도 맞으면)", style = MaterialTheme.typography.titleSmall)
    RuleSwitch("집 밖 + 화면 꺼짐", "집 와이파이가 아닐 때, 화면이 꺼져 있으면 들어요.", rules.away) {
        onChange(rules.copy(away = it))
    }
    HoursRule(
        "오래 화면 꺼둔 뒤 (기상)",
        "화면이 N시간 이상 꺼져 있으면 집이어도 듣고, 켠 뒤 30분까지 계속 들어요.",
        rules.sleepHours, default = 6,
    ) { onChange(rules.copy(sleepHours = it)) }
    HoursRule(
        "폰을 오래 쓰는 중",
        "N시간 이상 계속 켜 두고 쓰면(5분 이내로 끈 건 이어서 셈) 화면이 켜져 있어도 들어요.",
        rules.heavyUseHours, default = 2,
    ) { onChange(rules.copy(heavyUseHours = it)) }
    RuleSwitch("떨어뜨렸을 때", "떨어지는 움직임과 충격이 감지되면 10분간 들어요. 폰 찾을 때 이름 부르기.", rules.drop) {
        onChange(rules.copy(drop = it))
    }
    RuleSwitch("충전 중", "충전기에 꽂혀 있으면 집이든 화면이 켜졌든 들어요. 배터리 걱정 없음.", rules.charging) {
        onChange(rules.copy(charging = it))
    }
    RuleSwitch("이어폰 연결 중", "유선·블루투스 이어폰이 연결되면 들어요. 걷거나 운전할 때 편해요.", rules.headset) {
        onChange(rules.copy(headset = it))
    }
    Text("앱 화면을 보고 있을 땐 채팅 음성입력과 겹치지 않게 쉬어요.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun RuleSwitch(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(desc, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun HoursRule(title: String, desc: String, hours: Int, default: Int, onChange: (Int) -> Unit) {
    RuleSwitch(if (hours > 0) "$title: ${hours}시간" else title, desc, hours > 0) { onChange(if (it) default else 0) }
    if (hours > 0) {
        Slider(hours.toFloat(), { onChange(it.toInt().coerceIn(1, 12)) }, valueRange = 1f..12f, steps = 10)
    }
}

/** 빌레의 장기 기억. 주제별로 보고, 고정·삭제·직접 추가. 대화 중 "기억해 / 잊어"로도 바뀐다. */
@Composable
fun MemorySettings(
    memory: dev.eve.assistant.data.MemoryStore,
    talks: eve.core.memory.TalkKeeper,
    settings: SecureSettings,
    modifier: Modifier = Modifier,
) {
    val book by memory.book.collectAsState()
    var input by remember { mutableStateOf("") }
    SectionColumn(modifier) {
        Text("대화하다 알게 된 내용을 빌레가 주제별로 기억해요. \"내 이름은 ○○야, 기억해\"처럼 직접 알려줘도 되고, \"그거 잊어\"라고 하면 지워요. 기기 안에 저장되고, 대화할 때 AI 서버로 함께 보내져요(많으면 관련된 것부터). 고정한 기억은 꽉 차도 지워지지 않아요.",
            style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), label = { Text("직접 추가") }, singleLine = true)
            androidx.compose.material3.TextButton(onClick = {
                if (input.isNotBlank()) { memory.add(input); input = "" }
            }) { Text("추가") }
        }
        if (book.items.isEmpty()) Text("아직 기억하는 게 없어요.")
        eve.core.memory.MemoryTopic.entries.forEach { topic ->
            val list = book.items.filter { it.topic == topic }.sortedByDescending { it.updatedAt }
            if (list.isEmpty()) return@forEach
            Text("${topic.label} ${list.size}", style = MaterialTheme.typography.titleSmall)
            list.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.text)
                        if (item.source == eve.core.memory.MemorySource.AXIOM)
                            Text("엑시옴", style = MaterialTheme.typography.labelSmall, color = EveColors.SubText)
                    }
                    androidx.compose.material3.TextButton(onClick = { memory.setPinned(item.id, !item.pinned) }) {
                        Text(if (item.pinned) "고정 해제" else "고정")
                    }
                    androidx.compose.material3.TextButton(onClick = { memory.removeIds(setOf(item.id)) }) { Text("지우기") }
                }
            }
        }
        val fromAxiom = book.items.filter { it.source == eve.core.memory.MemorySource.AXIOM }
        if (fromAxiom.isNotEmpty()) {
            OutlinedButton(onClick = { memory.removeIds(fromAxiom.map { it.id }.toSet()) }, modifier = Modifier.fillMaxWidth()) {
                Text("엑시옴이 만든 기억 모두 지우기")
            }
        }
        if (book.items.isNotEmpty()) {
            OutlinedButton(onClick = { memory.clear() }, modifier = Modifier.fillMaxWidth()) { Text("모두 지우기") }
        }
        TalkMemorySettings(talks, settings)
    }
}

/** 지난 대화 요약: 켜고 끄기, 보기, 지우기. */
@Composable
private fun TalkMemorySettings(talks: eve.core.memory.TalkKeeper, settings: SecureSettings) {
    val book by talks.book.collectAsState()
    var on by remember { mutableStateOf(settings.talkMemoryEnabled) }
    RuleSwitch(
        "지난 대화 기억",
        "새 대화를 열거나 3분 동안 조용하면 AI가 대화를 짧게 요약해요. 요약만 폰에 암호화해 90일 보관하고, 대화할 때 AI 서버로 함께 보내져요. 끄면 요약을 모두 지워요.",
        on,
    ) {
        on = it
        settings.talkMemoryEnabled = it
        if (!it) talks.clear()
    }
    if (!on) return
    if (book.items.isEmpty()) Text("아직 요약한 대화가 없어요.")
    book.items.forEach { s ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(eve.core.memory.Talks.line(s), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.TextButton(onClick = { talks.removeIds(setOf(s.id)) }) { Text("지우기") }
        }
    }
    if (book.items.isNotEmpty()) {
        OutlinedButton(onClick = { talks.clear() }, modifier = Modifier.fillMaxWidth()) { Text("지난 대화 모두 지우기") }
    }
}
