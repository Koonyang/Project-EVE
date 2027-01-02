package dev.eve.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.travel.hasLocation
import eve.core.brief.BriefPart
import eve.core.brief.BriefText
import kotlinx.coroutines.launch

/** 아침 브리핑: 켜기, 넣을 항목, 권한. */
@Composable
fun BriefSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = app.settings
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(s.briefEnabled) }
    var parts by remember { mutableStateOf(s.briefParts) }
    var msg by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) } // 권한이 바뀌면 다시 그린다
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    fun ask() = launcher.launch(buildList {
        if (BriefPart.CALENDAR in parts) add(Manifest.permission.READ_CALENDAR)
        if (BriefPart.WEATHER in parts) { add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION) }
        if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray())

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToggleRow("아침 브리핑", "새벽 5시부터 낮 12시 사이에 처음 잠금을 풀 때 하루 한 번 카드로 보여줘요. 소리는 내지 않고, [읽어 줘]를 누르면 읽어요.", enabled) { on ->
            app.brief.setEnabled(on); enabled = on
            if (on) ask()
        }
        Text("넣을 것", style = MaterialTheme.typography.titleSmall)
        BriefPart.entries.forEach { p ->
            ToggleRow(p.label, when (p) {
                BriefPart.GENSHIN -> "맨 위에 레진과 쓸 수 있는 변환기. 설정 → 원신에서 연결해야 보여요."
                BriefPart.SILVER -> "맨 위에 기력과 자유 일정표. 설정 → 실버 팰리스에서 켜고 게임을 한 번 열어야 보여요."
                BriefPart.WEATHER -> "약 1km 단위로 줄인 위치를 Open-Meteo로 보내요. 위치는 저장하지 않아요."
                BriefPart.CALENDAR -> "오늘 남은 일정. 출발 알림이 계산해 둔 나갈 시각도 보여줘요."
                BriefPart.PERK -> "3일 안에 끝나는 것. 여기서 본 것은 오전 10시에 다시 알리지 않아요."
                BriefPart.SPEND -> "어제와 이번 달 합계."
            }, p in parts) { on -> parts = if (on) parts + p else parts - p; s.briefParts = parts; app.genshin.reschedule() }
        }
        val missing = remember(tick, parts) {
            buildList {
                if (BriefPart.CALENDAR in parts && !granted(Manifest.permission.READ_CALENDAR)) add("캘린더 권한이 없어 일정을 못 넣어요.")
                if (BriefPart.WEATHER in parts && !hasLocation(ctx)) add("위치 권한이 없어 날씨를 못 넣어요.")
                if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) add("알림 권한이 없어 브리핑이 안 떠요.")
            }
        }
        val always = remember(tick) { granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        val card = remember(tick) { EveAccessibilityService.instance != null }
        if (enabled) {
            missing.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
            if (missing.isNotEmpty()) EveButton({ ask() }) { Text("권한 요청") }
            if (BriefPart.WEATHER in parts && hasLocation(ctx) && !always) {
                Text("• 아침에 저절로 뜰 때도 날씨를 넣으려면 위치를 '항상 허용'으로 바꿔 주세요.", color = MaterialTheme.colorScheme.error)
                EveButton({ openAppInfo(ctx) }) { Text("위치 '항상 허용' 설정하러 가기") }
            }
            if (!card) Text("접근성이 꺼져 있어서 카드 대신 아침 8시쯤 알림으로 보내요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
        EveOutlineButton({
            msg = "모으는 중…"
            scope.launch { msg = if (app.brief.show()) "" else if (missing.any { "알림" in it }) "알림 권한을 먼저 허용해 주세요." else "${BriefText.NOTHING} 또는 폰 설정에서 브리핑 알림이 꺼져 있어요." }
        }, Modifier.fillMaxWidth()) { Text("지금 보기") }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
    }
}
