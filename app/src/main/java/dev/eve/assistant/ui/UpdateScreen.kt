package dev.eve.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.eve.assistant.BuildConfig
import dev.eve.assistant.EveApp
import dev.eve.assistant.update.UpdateUi
import kotlinx.coroutines.launch

private val ButtonShape = RoundedCornerShape(14.dp)

@Composable
private fun accentButtonColors() = ButtonDefaults.buttonColors(containerColor = EveColors.Accent, contentColor = EveColors.Text)

@Composable
fun UpdateScreen(app: EveApp, modifier: Modifier = Modifier) {
    val state by app.updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var hasToken by remember { mutableStateOf(app.settings.githubToken.isNotBlank()) }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("현재 버전 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.titleSmall)

        Text("GitHub 토큰", style = MaterialTheme.typography.titleSmall)
        Text(
            "GitHub → Settings → Developer settings → Fine-grained tokens\n" +
                "• Repository access: Only select → Project-EVE\n" +
                "• Permissions: Actions → Read-only",
            color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            token, { token = it }, Modifier.fillMaxWidth(),
            placeholder = { Text(if (hasToken) "저장됨 (바꾸려면 새로 입력)" else "github_pat_…") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
        OutlinedButton(enabled = token.isNotBlank(), shape = ButtonShape, onClick = {
            app.settings.githubToken = token
            token = ""
            hasToken = true
        }) { Text("토큰 저장") }

        Text("기기 설정", style = MaterialTheme.typography.titleSmall)
        Text(
            "• 설정 → 애플리케이션 → 빌레 → 출처를 알 수 없는 앱 설치 허용\n" +
                "• 보안 → 자동 차단이 켜져 있으면 설치가 막힐 수 있어요",
            color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scope.launch { app.updater.check(manual = true) } }, shape = ButtonShape, colors = accentButtonColors(),
                enabled = state !is UpdateUi.Checking && state !is UpdateUi.Downloading) { Text("지금 확인") }
            if (state is UpdateUi.Available) {
                Button(onClick = { scope.launch { app.updater.install() } }, shape = ButtonShape, colors = accentButtonColors()) { Text("설치") }
            }
        }
        Text(
            when (val s = state) {
                UpdateUi.Idle -> ""
                UpdateUi.Checking -> "확인 중…"
                UpdateUi.UpToDate -> "최신 버전이에요."
                is UpdateUi.Available -> "새 버전 (${s.c.runNumber})이 있어요."
                UpdateUi.Downloading -> "받는 중…"
                is UpdateUi.Error -> s.message
            },
            color = if (state is UpdateUi.Error) EveColors.Error else EveColors.SubText,
        )
    }
}

/** 채팅 상단 배너. 새 버전이 있거나 받는 중일 때만 보인다. */
@Composable
fun UpdateBanner(app: EveApp) {
    val state by app.updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val text = when (val s = state) {
        is UpdateUi.Available -> "새 버전이 있어요 · 설치"
        UpdateUi.Downloading -> "새 버전 받는 중…"
        is UpdateUi.Error -> if (s.message.isNotBlank()) "업데이트: ${s.message}" else null
        else -> null
    } ?: return
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(EveColors.AccentSoft, RoundedCornerShape(14.dp))
            .clickable(enabled = state is UpdateUi.Available) { scope.launch { app.updater.install() } }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}
