package dev.eve.assistant.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.backup.OpenedBackup
import eve.core.axiom.VaultItem
import eve.core.backup.AutoFeature
import eve.core.backup.BackupStep
import eve.core.backup.RecoveryCode
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

private sealed interface Step {
    data object Home : Step
    /** 켜려는데 예전 폰의 백업이 있다. */
    data class OldPhone(val items: List<VaultItem>) : Step
    data class NewCode(val code: String) : Step
    data class Pick(val items: List<VaultItem>) : Step
    data class EnterCode(val item: VaultItem) : Step
    data class Confirm(val opened: OpenedBackup) : Step
    data class Restored(val features: Set<AutoFeature>) : Step
}

/** 엑시옴 설정 안의 백업 칸. 폰이 잠겨 있으면 보여 주지 않는다. */
@Composable
fun BackupSection(app: EveApp) {
    val ctx = LocalContext.current
    fun isLocked() = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
    var locked by remember { mutableStateOf(isLocked()) }
    LifecycleResumeEffect(Unit) { locked = isLocked(); onPauseOrDispose { } }

    Text("백업", style = MaterialTheme.typography.titleSmall)
    if (locked) {
        Text("잠금을 풀면 볼 수 있어요.", style = MaterialTheme.typography.bodySmall)
        return
    }

    val backup = app.backup
    val scope = rememberCoroutineScope()
    val state by backup.state.collectAsState()
    var step by remember { mutableStateOf<Step>(Step.Home) }
    var enabled by remember { mutableStateOf(app.settings.backupEnabled) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("M/d HH:mm", Locale.KOREA) }

    fun go(next: Step) { step = next; typed = "" }
    fun run(wait: String, block: suspend () -> String?) {
        if (busy) return
        busy = true; msg = wait
        scope.launch {
            msg = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "실패했어요." }
            enabled = app.settings.backupEnabled
            busy = false
        }
    }
    val waking = "확인 중… (서버가 자고 있으면 1분쯤 걸려요)"
    fun openList() = run(waking) {
        val items = backup.list()
        if (items.isEmpty()) "보관함에 백업이 없어요." else { go(Step.Pick(items)); null }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val s = step) {
            Step.Home -> {
                Text("기억·루틴·생활 기록·혜택·비교 레포트·설정을 폰에서 잠근 뒤 올려요. API 키·대화 요약·목소리 정보는 안 담아요.",
                    style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                if (backup.hasKey) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("하루 한 번 자동 백업", Modifier.weight(1f))
                        Switch(enabled, { enabled = it; app.settings.backupEnabled = it })
                    }
                    Text("마지막 백업: " + (state.lastAt?.let { fmt.format(Date(it)) } ?: "없음"), style = MaterialTheme.typography.bodySmall)
                    state.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Button(enabled = !busy, onClick = {
                        run(waking) {
                            when (backup.backupNow()) {
                                BackupStep.UPLOAD -> "백업했어요."
                                BackupStep.SKIP -> "바뀐 게 없어서 지난 백업을 그대로 뒀어요."
                                BackupStep.ASK -> { go(Step.OldPhone(backup.list())); null }
                            }
                        }
                    }) { Text("지금 백업") }
                } else {
                    Button(enabled = !busy, onClick = {
                        run(waking) {
                            val items = backup.list()
                            go(if (items.isEmpty() || state.ownsVault) Step.NewCode(RecoveryCode.generate()) else Step.OldPhone(items))
                            null
                        }
                    }) { Text("백업 켜기") }
                }
                OutlinedButton(enabled = !busy, onClick = ::openList) { Text("백업에서 되돌리기") }
                if (backup.hasKey) TextButton(enabled = !busy, onClick = { msg = null; go(Step.NewCode(RecoveryCode.generate())) }) { Text("복구 코드 새로 만들기") }
                if (backup.canUndo()) TextButton(enabled = !busy, onClick = {
                    run("취소하는 중…") { backup.undo(); "되돌리기 전 상태로 돌려놨어요." }
                }) { Text("지난 되돌리기 취소") }
            }

            is Step.OldPhone -> {
                Text("예전 폰에서 올린 백업이 있어요. 되돌릴까요?")
                Button(onClick = { msg = null; go(Step.Pick(s.items)) }) { Text("되돌리기") }
                OutlinedButton(onClick = {
                    backup.startFresh(); msg = null
                    go(if (backup.hasKey) Step.Home else Step.NewCode(RecoveryCode.generate()))
                }) { Text("이 폰으로 새로 시작") }
                Text("새로 시작해도 예전 백업을 바로 지우지는 않아요. 새 백업이 쌓이면 오래된 것부터 지워져요.",
                    style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            }

            is Step.NewCode -> {
                SecureScreen()
                Text("복구 코드", style = MaterialTheme.typography.titleSmall)
                Text(RecoveryCode.format(s.code), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                Text("이 코드가 없으면 백업을 아무도 열 수 없어요. 저도, 서버도요. 폰 말고 다른 곳에 적어 두세요." +
                    if (backup.hasKey) " 예전 백업은 예전 코드로만 열려요." else "", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { copySecret(ctx, RecoveryCode.format(s.code)) }) { Text("복사") }
                    OutlinedButton(onClick = {
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "빌레 복구 코드: ${RecoveryCode.format(s.code)}"), null))
                    }) { Text("공유") }
                }
                OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("적어 둔 코드의 마지막 4자") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && RecoveryCode.endsWith(s.code, typed), onClick = {
                        run("백업하는 중… (서버가 자고 있으면 1분쯤 걸려요)") {
                            try { backup.enable(s.code) } finally { go(Step.Home) }
                            "백업을 켜고 첫 백업을 올렸어요."
                        }
                    }) { Text("이 코드로 켜기") }
                    TextButton(enabled = !busy, onClick = { go(Step.Home) }) { Text("취소") }
                }
            }

            is Step.Pick -> {
                Text("어느 백업으로 되돌릴까요?")
                s.items.forEach { i ->
                    OutlinedButton(onClick = { go(Step.EnterCode(i)) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${localTime(i.createdAt, fmt)} · ${(i.bytes + 1023) / 1024}KB")
                    }
                }
                TextButton(onClick = { go(Step.Home) }) { Text("취소") }
            }

            is Step.EnterCode -> {
                SecureScreen()
                OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("복구 코드 24자") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && RecoveryCode.parse(typed) != null, onClick = {
                        val code = RecoveryCode.parse(typed)!!
                        run("여는 중…") { go(Step.Confirm(backup.open(s.item.id, code))); null }
                    }) { Text("열기") }
                    TextButton(enabled = !busy, onClick = { msg = null; go(Step.Home) }) { Text("취소") }
                }
            }

            is Step.Confirm -> {
                Text("${s.opened.data.summary()}. 지금 폰의 내용을 바꿔요. 7일 안에는 취소할 수 있어요.")
                val lost = remember(s) { s.opened.data.lostEntries(app.lifeLog.book.value) }
                if (lost > 0) Text("이 백업에 없는 생활 기록 ${lost}건은 사라져요.", color = MaterialTheme.colorScheme.error)
                val lostPerks = remember(s) { s.opened.data.lostPerks(app.perks.book.value) }
                if (lostPerks > 0) Text("이 백업에 없는 혜택 ${lostPerks}개는 사라져요.", color = MaterialTheme.colorScheme.error)
                val lostReports = remember(s) { s.opened.data.lostReports(app.compare.store.book.value) }
                if (lostReports > 0) Text("이 백업에 없는 비교 레포트 ${lostReports}개는 사라져요.", color = MaterialTheme.colorScheme.error)
                if (s.opened.data.lifeLog == null) Text("이 백업에는 생활 기록이 없어서 폰의 기록은 그대로 둬요.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = {
                        run("되돌리는 중…") { go(Step.Restored(backup.restore(s.opened))); null }
                    }) { Text("되돌리기") }
                    TextButton(enabled = !busy, onClick = { go(Step.Home) }) { Text("취소") }
                }
            }

            is Step.Restored -> {
                Text("되돌렸어요.")
                if (s.features.isNotEmpty()) {
                    Text("안전하게 꺼 뒀어요. 쓰려면 설정에서 다시 켜 주세요:")
                    s.features.forEach { Text("• ${it.label}") }
                }
                Text("API 키와 목소리 등록은 백업에 없어요. 새 폰이면 다시 넣어 주세요.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { go(Step.Home) }) { Text("확인") }
            }
        }
        msg?.let { Text(it) }
    }
}

private fun localTime(iso: String, fmt: SimpleDateFormat): String =
    runCatching { fmt.format(Date.from(Instant.parse(iso))) }.getOrDefault(iso)

/** 복구 코드가 보이는 동안 화면 캡처와 최근 앱 미리보기를 막는다. */
@Composable
private fun SecureScreen() {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        val window = generateSequence(ctx) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** 붙여넣기 미리보기에 코드가 보이지 않게 민감 표시를 단다. */
private fun copySecret(ctx: Context, text: String) {
    val clip = ClipData.newPlainText("빌레 복구 코드", text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
