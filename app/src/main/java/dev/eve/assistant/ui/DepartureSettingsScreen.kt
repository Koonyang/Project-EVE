package dev.eve.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.travel.hasLocation

/** 출발 알림: 동의 안내, TMAP 키, 여유 시간, 권한. */
@Composable
fun DepartureSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = app.settings
    var enabled by remember { mutableStateOf(s.departureEnabled) }
    val key = rememberTextEdit(s.tmapKey)
    val buffer = rememberTextEdit(s.departureBufferMin.toString())
    val limit = rememberTextEdit(s.tmapDailyLimit.toString())
    var msg by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) } // 권한이 바뀌면 다시 그린다
    val perms = remember {
        buildList {
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++; app.departures.wake() }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }

    fun save(): Boolean {
        val b = buffer.text.trim().toIntOrNull()?.takeIf { it in 0..60 }
        val l = limit.text.trim().toIntOrNull()?.takeIf { it in 1..10_000 }
        if (b == null) { msg = "여유 시간은 0~60분으로 넣어 주세요."; return false }
        if (l == null) { msg = "하루 조회 한도는 1 이상으로 넣어 주세요."; return false }
        s.tmapKey = key.text; s.departureBufferMin = b; s.tmapDailyLimit = l
        key.saved(s.tmapKey); buffer.saved("$b"); limit.saved("$l")
        msg = "저장했어요."
        return true
    }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("출발 알림", Modifier.weight(1f))
            Switch(enabled, { on ->
                when {
                    !on -> { app.departures.setEnabled(false); enabled = false; msg = "" }
                    !save() -> Unit
                    s.tmapKey.isBlank() -> msg = "TMAP 키를 먼저 넣어 주세요."
                    else -> { app.departures.setEnabled(true); enabled = true; msg = ""; launcher.launch(perms) }
                }
            })
        }
        Text(
            "캘린더에 장소가 적힌 약속이 있으면 대중교통으로 걸리는 시간을 구해서, 나갈 시각 10분 전과 정각에 알려줘요.\n\n" +
                "현재 위치와 목적지, 일정의 장소 이름은 TMAP으로 보내요. 위치는 저장하지 않아요. 이 키는 '근처 약국'처럼 주변을 찾을 때도 써요(출발 알림을 꺼도 돼요).",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText,
        )
        if (enabled) {
            val missing = remember(tick) {
                buildList {
                    if (!granted(Manifest.permission.READ_CALENDAR)) add("캘린더 권한이 없어요.")
                    if (!hasLocation(ctx)) add("위치 권한이 없어요.")
                    if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) add("알림 권한이 없어요.")
                }
            }
            val background = remember(tick) { granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            missing.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
            if (missing.isNotEmpty()) EveButton({ launcher.launch(perms) }) { Text("권한 요청") }
            if (!background) {
                Text("• 앱을 안 보고 있을 때도 계산하려면 위치를 '항상 허용'으로 바꿔 주세요.", color = MaterialTheme.colorScheme.error)
                EveButton({ openAppInfo(ctx) }) { Text("위치 '항상 허용' 설정하러 가기") }
            }
        }
        OutlinedTextField(key.text, { key.text = it }, Modifier.fillMaxWidth(), label = { Text("TMAP 앱 키") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        Text("openapi.sk.com에서 앱을 만들고 'TMAP 대중교통'(길찾기)과 'TMAP'(장소 찾기) 상품을 둘 다 신청하세요.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        val number = KeyboardOptions(keyboardType = KeyboardType.Number)
        OutlinedTextField(buffer.text, { buffer.text = it }, Modifier.fillMaxWidth(), label = { Text("여유 시간(분)") }, singleLine = true, keyboardOptions = number)
        OutlinedTextField(limit.text, { limit.text = it }, Modifier.fillMaxWidth(), label = { Text("하루 조회 한도(신청한 상품에 맞게)") }, singleLine = true, keyboardOptions = number)
        EveButton({ if (save()) app.departures.wake() }) { Text("저장") }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
    }
}
