package dev.eve.assistant.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.aware.EveNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AppRow(val pkg: String, val label: String)

/** 알림 읽기 / 화면 인식 설정. 기능마다 따로 켜고 끈다. */
@Composable
fun AwareSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = app.settings
    var notice by remember { mutableStateOf(s.noticeAwareEnabled) }
    var screen by remember { mutableStateOf(s.screenAwareEnabled) }
    var chat by remember { mutableStateOf(s.chatAwareEnabled) }
    var adSkip by remember { mutableStateOf(s.adSkipEnabled) }
    var excluded by remember { mutableStateOf(s.awareExcludedApps) }
    var listenerOn by remember { mutableStateOf(EveNotificationListener.isEnabled(ctx)) }
    var accessOn by remember { mutableStateOf(EveAccessibilityService.isEnabled(ctx)) }
    var apps by remember { mutableStateOf<List<AppRow>>(emptyList()) }

    LifecycleResumeEffect(Unit) {
        listenerOn = EveNotificationListener.isEnabled(ctx)
        accessOn = EveAccessibilityService.isEnabled(ctx)
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { AppRow(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .filter { it.pkg != ctx.packageName }
                .distinctBy { it.pkg }
                .sortedBy { it.label }
        }
    }
    fun open(action: String) = runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ToggleRow("알림 읽기", "문자·카톡 알림을 보고 광고 번호 차단, 일정 캘린더 등록을 제안해요. 결제 문자는 AI로 보내지 않아요.", notice) { on ->
                s.noticeAwareEnabled = on; notice = on
                if (on && !listenerOn) open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
            if (notice && !listenerOn) Text("알림 접근 권한에서 빌레를 허용해 주세요.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        item {
            ToggleRow("화면 인식", "보고 있는 화면에서 일정을 찾아 제안하고, \"이거 봐줘\"라고 하면 화면을 읽어요.", screen) { on ->
                s.screenAwareEnabled = on; screen = on
                if (on && !accessOn) open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
            if (screen && !accessOn) Text("접근성 설정에서 빌레를 켜 주세요.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        item {
            ToggleRow("대화에서 약속 찾기", "카톡·문자 대화창을 보고 있을 때, 서로 정한 약속이 있으면 캘린더에 넣을지 물어봐요. " +
                "화면에 보이는 대화를 이름·전화번호를 가려 설정한 AI로 보내요.", chat) { on ->
                s.chatAwareEnabled = on; chat = on
                if (on && !accessOn) open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
            if (chat && !accessOn) Text("접근성 설정에서 빌레를 켜 주세요.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        item {
            ToggleRow("유튜브 광고 건너뛰기", "광고에 [건너뛰기]가 뜨면 대신 눌러요. 건너뛸 수 없는 광고는 그대로 나와요.", adSkip) { on ->
                s.adSkipEnabled = on; adSkip = on
                if (on && !accessOn) open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
            if (adSkip && !accessOn) Text("접근성 설정에서 빌레를 켜 주세요.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text("내용은 저장하지 않아요. 시크릿 모드·은행 앱·비밀번호 화면은 보지 않아요.",
                style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        item { Text("보지 않을 앱", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        items(apps, key = { it.pkg }) { a ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = a.pkg in excluded, onCheckedChange = { c ->
                    excluded = if (c) excluded + a.pkg else excluded - a.pkg
                    s.awareExcludedApps = excluded
                })
                Text(a.label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun ToggleRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
