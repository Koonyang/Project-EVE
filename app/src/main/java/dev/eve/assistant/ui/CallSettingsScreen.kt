package dev.eve.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import dev.eve.assistant.call.CallActions
import dev.eve.assistant.call.CallNotifier
import dev.eve.assistant.call.audioPermission
import dev.eve.assistant.call.scheduleCallWatch
import dev.eve.assistant.call.stopCallWatch
import dev.eve.assistant.voice.OfflineAsr
import eve.core.call.CallFollowUps

private const val CONSENT = """통화가 끝나면 폰 기본 통화녹음 파일을 빌레가 읽어 할 일을 찾아요.

• 받아쓰기는 이 폰 안에서만 해요(오프라인 음성 인식).
• AI에는 전화번호·계좌·카드·주민번호·비밀번호·인증번호와 상대 이름을 가린 글만 보내요.
• 받아쓴 글과 음성은 저장하지 않고 바로 지워요. 녹음 파일은 건드리지 않아요.
• 저장된 연락처와의 통화만 처리하고, 모르는 번호는 건너뛰어요.
• 제안은 암호화해 7일만 보관하고, 누르기 전엔 아무것도 실행하지 않아요.
• 잠금화면 알림엔 내용이 보이지 않아요.

녹음·분석 사실은 통화 상대에게 알리는 게 좋아요."""

/** 통화 후 할 일 설정. 켤 때 동의를 받고, 끄면 모든 대기 제안을 지운다. */
@Composable
fun CallSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = app.settings
    var enabled by remember { mutableStateOf(s.callFollowUpEnabled) }
    var consent by remember { mutableStateOf(false) }
    val pending by app.callFollowUps.items.collectAsState()
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var tick by remember { mutableIntStateOf(0) }
    val perms = buildList {
        add(audioPermission()); add(Manifest.permission.READ_CONTACTS)
        if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    fun turnOn() {
        s.callWatermark = System.currentTimeMillis() / 1000 // 지금 이후 통화만
        s.callFollowUpEnabled = true
        enabled = true
        scheduleCallWatch(app)
        launcher.launch(perms.toTypedArray())
    }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("통화 후 할 일 제안", Modifier.weight(1f))
            Switch(enabled, { on ->
                if (on) consent = true else {
                    s.callFollowUpEnabled = false; enabled = false; stopCallWatch(app)
                }
            })
        }
        Text("예: \"다음 달 2일이 지수 생일\" → 캘린더 저장, \"토요일에 부산 가\" → 버스 예약 알아보기",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)

        if (enabled) {
            @Suppress("UNUSED_EXPRESSION") tick // 권한 결과 뒤 다시 그리기
            val missing = buildList {
                if (perms.any { !granted(it) }) add("권한(오디오 파일·연락처·알림)이 없어요.")
                if (!OfflineAsr.isInstalled(ctx)) add("기본 설정에서 오프라인 음성 인식 모델을 받아 주세요.")
                if (!s.isConfigured) add("프리셋에서 AI 키를 설정해 주세요.")
            }
            missing.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
            if (perms.any { !granted(it) }) OutlinedButton({ launcher.launch(perms.toTypedArray()) }) { Text("권한 요청") }
            Text("폰 전화 앱에서 '통화 자동 녹음'을 켜 둬야 해요. (일반 앱은 통화를 직접 녹음할 수 없어요)",
                style = MaterialTheme.typography.bodySmall)
        }

        if (pending.isNotEmpty()) {
            Text("대기 중인 제안", style = MaterialTheme.typography.titleSmall)
            pending.forEach { p ->
                Column {
                    Text(CallFollowUps.question(p.item))
                    if (p.item is eve.core.call.FollowUp.Ask) {
                        var answer by remember(p.id) { mutableStateOf("") }
                        OutlinedTextField(answer, { answer = it.take(CallFollowUps.MAX_ANSWER) }, Modifier.fillMaxWidth(), singleLine = true)
                    Row {
                        TextButton(enabled = answer.isNotBlank(), onClick = {
                            dev.eve.assistant.call.answerFollowUp(ctx, p.id, answer.trim()); CallNotifier.cancel(ctx, p.id)
                        }) { Text("답하기") }
                        TextButton({ app.callFollowUps.remove(p.id); CallNotifier.cancel(ctx, p.id) }) { Text("지우기") }
                    }
                    } else Row {
                        TextButton({
                            CallActions.run(ctx, p.item)?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show() }
                            app.callFollowUps.remove(p.id); CallNotifier.cancel(ctx, p.id)
                        }) { Text(CallFollowUps.actionLabel(p.item)) }
                        TextButton({ app.callFollowUps.remove(p.id); CallNotifier.cancel(ctx, p.id) }) { Text("지우기") }
                    }
                }
            }
            OutlinedButton({
                CallNotifier.cancelAll(ctx, pending.map { it.id }); app.callFollowUps.clear()
            }, Modifier.fillMaxWidth()) { Text("모두 지우기") }
        }
    }

    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text("통화 내용 분석에 동의할까요?") },
        text = { Text(CONSENT) },
        confirmButton = { TextButton({ consent = false; turnOn() }) { Text("동의하고 켜기") } },
        dismissButton = { TextButton({ consent = false }) { Text("취소") } },
    )
}
