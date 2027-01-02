package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.power.BatteryNap
import eve.core.power.Nap

/** 배터리 절전: 물을지, 절전을 바로 켤 권한이 있는지. */
@Composable
fun BatterySettings(app: EveApp, modifier: Modifier = Modifier) {
    var on by remember { mutableStateOf(app.settings.batteryNapEnabled) }
    var can by remember { mutableStateOf(app.nap.canSwitch()) }
    LifecycleResumeEffect(Unit) { can = app.nap.canSwitch(); onPauseOrDispose {} }
    val small = MaterialTheme.typography.bodySmall
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToggleRow("배터리 ${Nap.ASK_AT}%에 절전 묻기", "승인하면 절전 모드를 켜고 빌레도 자요. 거절하면 충전할 때까지 다시 묻지 않아요.", on) { on = it; app.nap.setEnabled(it) }
        Text("자는 동안 이름 호출, 화면·알림 읽기, 게임 화면 읽기를 쉬어요. 출발 알림, 표 감시, 부재중 안내, 결제 기록은 계속해요. 충전하거나 절전을 끄면 일어나요.", style = small, color = EveColors.SubText)
        if (can) Text("✓ 절전 모드를 바로 켤 수 있어요.")
        else {
            Text("지금은 승인하면 절전 설정 화면이 열리고, 거기서 직접 켜야 해요. 바로 켜지게 하려면 PC에 폰을 연결해 한 번만 실행해 주세요.")
            SelectionContainer { Text(BatteryNap.GRANT, style = small) }
        }
    }
}
