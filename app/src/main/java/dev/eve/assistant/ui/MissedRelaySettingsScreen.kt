package dev.eve.assistant.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.call.MissedCallRelayRunner
import dev.eve.assistant.call.SirenService
import dev.eve.assistant.call.SirenSound
import eve.core.call.MissedCallRelay
import eve.core.call.RelayConfig
import eve.core.call.RelayContact
import eve.core.call.Siren

/** 부재중 비상 안내: 지켜볼 사람, 비상연락처, 권한. 켜는 것이 자동 발송 동의다. */
@Composable
fun MissedRelaySettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var config by remember { mutableStateOf(app.missedRelay.get()) }
    var pickEmergency by rememberSaveable { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    LifecycleResumeEffect(Unit) { tick++; config = app.missedRelay.get(); onPauseOrDispose {} }

    fun change(f: (RelayConfig) -> RelayConfig) {
        config = app.missedRelay.update { old ->
            // 고를 사람이 남지 않으면 켜져 있어도 아무 일도 못 하니 끈다.
            f(old).let { if (it.watched.isEmpty() || it.emergency.isEmpty()) it.copy(enabled = false) else it }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode != Activity.RESULT_OK || uri == null) return@rememberLauncherForActivityResult
        val picked = readContact(ctx, uri)
        val key = picked?.let { MissedCallRelay.normalize(it.number) }
        msg = when {
            picked == null || key.isNullOrEmpty() -> "전화번호를 읽지 못했어요."
            (config.watched + config.emergency).any { MissedCallRelay.normalize(it.number) == key } -> "이미 넣은 번호예요."
            else -> {
                change { if (pickEmergency) it.copy(emergency = it.emergency + picked) else it.copy(watched = it.watched + picked) }
                if (MissedCallRelay.isLandline(picked.number)) "집 전화는 문자를 못 받아서 이 번호로는 문자를 보내지 않아요." else ""
            }
        }
    }
    fun pick(emergency: Boolean) {
        pickEmergency = emergency
        runCatching { picker.launch(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)) }.onFailure { msg = "연락처 앱을 열 수 없어요." }
    }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("부재중 비상 안내", Modifier.weight(1f))
            Switch(config.enabled, { on ->
                when {
                    !on -> { change { it.copy(enabled = false) }; msg = "" }
                    config.watched.isEmpty() || config.emergency.isEmpty() -> msg = "지켜볼 사람과 비상연락처를 먼저 넣어 주세요."
                    else -> {
                        change { it.copy(enabled = true, since = System.currentTimeMillis()) }
                        msg = ""
                        perms.launch(MissedCallRelayRunner.PERMISSIONS)
                    }
                }
            })
        }
        Text(
            "지켜볼 사람의 전화를 ${MissedCallRelay.WINDOW_MIN}분 안에 ${MissedCallRelay.MISSES}번 못 받으면, 확인을 묻지 않고 비상연락처를 문자로 알려줘요. " +
                "같은 사람 일로는 1시간에 한 번만 보내요.\n\n" +
                "받거나 다시 걸면 처음부터 세고, 직접 거절한 전화는 세지 않아요. 카톡 통화는 셀 수 없고, 폰이 꺼졌거나 신호가 없으면 작동하지 않아요. 문자 요금이 들 수 있어요.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText,
        )
        if (config.enabled) {
            val missing = remember(tick) {
                MissedCallRelayRunner.PERMISSIONS.any { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            }
            if (missing) {
                Text("• 전화·통화 기록·문자·알림 권한이 모두 있어야 작동해요.", color = MaterialTheme.colorScheme.error)
                EveButton({ perms.launch(MissedCallRelayRunner.PERMISSIONS) }) { Text("권한 요청") }
                TextButton({ openAppInfo(ctx) }) { Text("요청 창이 안 뜨면 앱 정보에서 허용") }
            }
        }
        People("지켜볼 사람", config.watched, { pick(false) }) { c -> change { it.copy(watched = it.watched - c) } }
        People("비상연락처", config.emergency, { pick(true) }) { c -> change { it.copy(emergency = it.emergency - c) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("비상연락처에도 문자로 알리기", Modifier.weight(1f))
            Switch(config.tellEmergency, { on -> change { it.copy(tellEmergency = on) } })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("비상 사이렌도 울리기", Modifier.weight(1f))
            Switch(config.siren, { on -> change { it.copy(siren = on) } })
        }
        Text(
            "문자를 보낼 때 이 폰에서도 최대 볼륨으로 ${Siren.MAX_MS / 60_000}분까지 울려요. 무음이어도 울리니 회의나 영화관에서도 울릴 수 있어요. " +
                "알림의 [끄기]를 누르거나 전화를 받으면 멈춰요. 방해 금지에서 알람을 막아 두면 안 들릴 수 있어요.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText,
        )
        if (config.siren) {
            val ringing by SirenService.ringing.collectAsState()
            EveButton({ if (ringing) SirenService.stop(ctx) else SirenService.start(ctx, null) }) {
                Text(if (ringing) "멈추기" else "시험 울리기")
            }
            if (Build.VERSION.SDK_INT < 35 && !remember(tick) { SirenSound.canLiftDnd(ctx) }) {
                TextButton({ runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } }) {
                    Text("방해 금지 중에도 울리게 접근 허용")
                }
            }
        }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
        val preview = config.watched.firstOrNull()?.let { MissedCallRelay.messages(it, config) }.orEmpty()
        if (preview.isNotEmpty()) Text("이렇게 보내요", style = MaterialTheme.typography.titleSmall)
        preview.forEach {
            Text("${it.to.name} 님에게\n${it.body}", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
    }
}

@Composable
private fun People(title: String, list: List<RelayContact>, onAdd: () -> Unit, onRemove: (RelayContact) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    list.forEach { c ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${c.name}  ${c.number}", Modifier.weight(1f))
            TextButton({ onRemove(c) }) { Text("빼기") }
        }
    }
    EveButton(onAdd) { Text("연락처에서 추가") }
}

/** 고른 번호 하나만 읽는다. 선택기가 그 항목의 읽기 권한을 준다. */
private fun readContact(ctx: Context, uri: Uri): RelayContact? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
        if (!c.moveToFirst()) return@use null
        val number = c.getString(1)?.trim().orEmpty()
        RelayContact(c.getString(0)?.trim()?.ifEmpty { null } ?: number, number)
    }
}.getOrNull()
