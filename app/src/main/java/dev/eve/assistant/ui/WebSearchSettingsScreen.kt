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

/** Tavily 검색 키. 비우면 빌레는 네이버 검색 화면을 열어 주기만 한다. */
@Composable
fun WebSearchSettings(settings: SecureSettings, modifier: Modifier = Modifier) {
    val key = rememberTextEdit(settings.tavilyKey)
    var msg by remember { mutableStateOf("") }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "키를 넣으면 빌레가 직접 검색하고 페이지를 읽어서 답해요. " +
                "app.tavily.com에 가입하면 카드 없이 키가 나와요. 한 달에 1,000번까지 무료예요. 검색어는 Tavily로 보내요.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText,
        )
        OutlinedTextField(key.text, { key.text = it }, Modifier.fillMaxWidth(), label = { Text("Tavily 키") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        SaveButton(key) {
            settings.tavilyKey = key.text
            key.saved(settings.tavilyKey)
            msg = if (settings.tavilyKey.isNotBlank()) "저장했어요." else "비워 뒀어요. 검색은 네이버 화면을 열어 주는 방식으로 해요."
        }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
    }
}
