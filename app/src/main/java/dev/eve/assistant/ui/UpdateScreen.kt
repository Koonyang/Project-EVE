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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.eve.assistant.BuildConfig
import dev.eve.assistant.CrashStore
import dev.eve.assistant.EveApp
import dev.eve.assistant.update.UpdateUi
import kotlinx.coroutines.launch

private val ButtonShape = RoundedCornerShape(14.dp)
private const val BLOCKER_TEXT = "설치가 막혔나요? · 자동 차단 끄러 가기"

@Composable
fun UpdateScreen(app: EveApp, modifier: Modifier = Modifier) {
    val state by app.updater.state.collectAsState()
    val token = rememberTextEdit("")
    var hasToken by remember { mutableStateOf(app.settings.githubToken.isNotBlank()) }

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("현재 버전 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.titleSmall)

        Text("기기 설정", style = MaterialTheme.typography.titleSmall)
        Text(
            "• 설정 → 애플리케이션 → 빌레 → 출처를 알 수 없는 앱 설치 허용\n" +
                "• 보안 → 자동 차단이 켜져 있으면 설치할 때 그 화면을 열어 드려요. 끄고 돌아오면 설치가 이어져요",
            color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EveButton(onClick = { app.updater.requestCheck(manual = true) }, shape = ButtonShape,
                enabled = state !is UpdateUi.Checking && state !is UpdateUi.Downloading) { Text("지금 확인") }
            if (state is UpdateUi.Available) {
                EveButton(onClick = { app.updater.requestInstall() }, shape = ButtonShape) { Text("설치") }
            }
        }
        if ((state as? UpdateUi.Available)?.stopped == true) {
            OutlinedButton(shape = ButtonShape, onClick = { app.updater.goToBlocker() }) { Text(BLOCKER_TEXT) }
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
        Text("GitHub 토큰 (선택)", style = MaterialTheme.typography.titleSmall)
        Text(
            "저장소가 공개면 없어도 돼요. 비공개로 바꿨을 때만 넣어 주세요.\n" +
                "GitHub → Settings → Developer settings → Fine-grained tokens\n" +
                "• Repository access: Only select → Project-EVE\n" +
                "• Permissions: Contents → Read-only",
            color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            token.text, { token.text = it }, Modifier.fillMaxWidth(),
            placeholder = { Text(if (hasToken) "저장됨 (바꾸려면 새로 입력)" else "github_pat_…") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true,
            shape = RoundedCornerShape(16.dp),
        )
        OutlinedButton(enabled = token.text.isNotBlank(), shape = ButtonShape, onClick = {
            app.settings.githubToken = token.text
            token.saved("")
            hasToken = true
        }) { Text("토큰 저장") }
        CrashSection(app.crashes)
    }
}

/** 앱이 꺼진 기록. 폰 밖으로 보내지 않고, 고칠 때 붙여 넣을 수 있게 복사만 해 준다. */
@Composable
private fun CrashSection(store: CrashStore) {
    val clipboard = LocalClipboardManager.current
    var logs by remember { mutableStateOf(store.all()) }
    var open by remember { mutableStateOf(false) }
    Text("오류 기록", style = MaterialTheme.typography.titleSmall)
    Text(
        if (logs.isEmpty()) "앱이 갑자기 꺼진 적이 없어요."
        else "앱이 꺼진 기록 ${logs.size}건 · 최근 ${logs.first().lineSequence().first().take(19)}",
        color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium,
    )
    if (logs.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(shape = ButtonShape, onClick = { open = !open }) { Text(if (open) "접기" else "보기") }
        OutlinedButton(shape = ButtonShape, onClick = { clipboard.setText(AnnotatedString(logs.first())) }) { Text("최근 것 복사") }
        OutlinedButton(shape = ButtonShape, onClick = { store.clear(); logs = emptyList() }) { Text("지우기") }
    }
    if (open) SelectionContainer { Text(logs.first(), style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun BannerLine(text: String, enabled: Boolean = true, onClick: () -> Unit) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .background(EveColors.AccentSoft, RoundedCornerShape(14.dp))
        .clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 10.dp),
)

/** 채팅 상단 배너. 새 버전이 있거나 받는 중일 때만 보인다. */
@Composable
fun UpdateBanner(app: EveApp) {
    val state by app.updater.state.collectAsState()
    val text = when (val s = state) {
        is UpdateUi.Available -> "새 버전이 있어요 · 설치"
        UpdateUi.Downloading -> "새 버전 받는 중…"
        else -> null
    } ?: return
    BannerLine(text, enabled = state is UpdateUi.Available) { app.updater.requestInstall() }
    if ((state as? UpdateUi.Available)?.stopped == true) BannerLine(BLOCKER_TEXT) { app.updater.goToBlocker() }
}
