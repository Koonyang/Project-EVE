package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.SecureSettings

/** 네이버 검색 API 키. 비우면 빌레는 검색 화면을 열어 주기만 한다. */
@Composable
fun WebSearchSettings(settings: SecureSettings, modifier: Modifier = Modifier) {
    var id by remember { mutableStateOf(settings.naverId) }
    var secret by remember { mutableStateOf(settings.naverSecret) }
    var msg by remember { mutableStateOf("") }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "키를 넣으면 빌레가 직접 검색하고 페이지를 읽어서 답해요. " +
                "developers.naver.com에서 애플리케이션을 등록하고 사용 API로 '검색'을 고르면 Client ID와 Secret이 나와요. 하루 2만5천 번까지 무료예요.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText,
        )
        OutlinedTextField(id, { id = it }, Modifier.fillMaxWidth(), label = { Text("Client ID") }, singleLine = true)
        OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), label = { Text("Client Secret") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        EveButton(onClick = {
            settings.naverId = id; settings.naverSecret = secret
            msg = if (settings.naverConfigured) "저장했어요." else "비워 뒀어요. 검색은 화면을 열어 주는 방식으로 해요."
        }) { Text("저장") }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
    }
}
