package dev.eve.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.ride.RideService
import dev.eve.assistant.ride.Rides
import dev.eve.assistant.travel.hasLocation

/** 내릴 역 깨우기: 쓰는 법, 권한, 지금 상태, 역 세기 정확도. */
@Composable
fun RideSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val now by RideService.progress.collectAsState()
    val perms = remember {
        buildList {
            add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val small = MaterialTheme.typography.bodySmall
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("타기 전이나 탄 뒤에 \"강남역에서 깨워 줘\"라고 말하세요. 한 정거장 전에 진동하고, 도착하면 누를 때까지 더 세게 깨워요. 갈아타는 곳에서도 깨워요.")
        Text("이어폰을 꼈으면 이어폰으로도 말해요. 지하에서 위치가 끊기면 걸리는 시간과 열차의 흔들림으로 어림하고, 헷갈리면 일찍 깨워요. 어림이라 중요한 날에는 알람도 같이 맞추세요.\n\n" +
            "현재 위치와 내릴 곳은 TMAP으로 한 번 보내요(하루 조회 1번). 가는 동안의 위치는 저장하거나 보내지 않아요.", style = small, color = EveColors.SubText)
        now?.let { Text(it, style = MaterialTheme.typography.titleMedium); EveButton({ Rides.stop(ctx) }) { Text("끄기") } }
        val missing = remember(tick) {
            buildList {
                if (app.settings.tmapKey.isBlank()) add("출발 알림 설정에 TMAP 키를 넣어 주세요.")
                if (!hasLocation(ctx)) add("위치 권한이 없어요.")
                if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) add("알림 권한이 없어요.")
            }
        }
        missing.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
        if (remember(tick) { perms.any { !granted(it) } }) EveButton({ launcher.launch(perms) }) { Text("권한 요청") }
        if (!remember(tick) { granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
            Text("• 화면을 끄고 이름을 불러 시키려면 위치를 '항상 허용'으로 바꿔 주세요.", color = MaterialTheme.colorScheme.error)
            EveButton({ openAppInfo(ctx) }) { Text("위치 '항상 허용' 설정하러 가기") }
        }
        remember(now) { app.settings.rideCount }?.split(',')?.takeIf { it.size == 2 }?.let { (shake, seen) ->
            Text("지난번 역 세기: 흔들림으로 ${shake}역, 위치로 ${seen}역. 비슷할수록 지하에서 잘 맞아요.", style = small, color = EveColors.SubText)
        }
    }
}
