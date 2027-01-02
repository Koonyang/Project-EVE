package dev.eve.assistant.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.aware.EveNotificationListener
import eve.core.doze.Doze
import eve.core.doze.DozeText
import java.time.ZoneId

/** 잠들면 끄기: 켜기, 필요한 허용, 마지막 기록. */
@Composable
fun DozeSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(app.settings.dozeEnabled) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val small = MaterialTheme.typography.bodySmall
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToggleRow("영상 보다 잠들면 끄기", "밤 ${Doze.FROM_HOUR}시부터 아침 ${Doze.TO_HOUR}시까지, ${Doze.IDLE_MIN}분 동안 폰을 안 건드리면 소리를 1분 동안 줄이고 멈춘 뒤 화면을 꺼요.", on) { on = it; app.settings.dozeEnabled = it }
        Text("소리가 줄어드는 동안 화면을 건드리면 원래대로 돌아와요. 게임이나 통화 중에는 하지 않아요. 터치는 했는지만 알고 어디를 눌렀는지는 몰라요.", style = small, color = EveColors.SubText)
        if (on && !remember(tick) { EveAccessibilityService.isEnabled(ctx) }) {
            Text("• 접근성에서 빌레를 켜야 동작해요.", color = MaterialTheme.colorScheme.error)
            EveButton({ ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("접근성 설정 열기") }
        }
        if (on && !remember(tick) { EveNotificationListener.isEnabled(ctx) }) {
            Text("• 알림 접근을 켜면 영상 제목과 멈춘 위치도 기억해요.", style = small)
            EveButton({ ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("알림 접근 설정 열기") }
        }
        Text(remember(tick) { DozeText.answer(app.settings.dozeRecord, ZoneId.systemDefault()) })
    }
}
