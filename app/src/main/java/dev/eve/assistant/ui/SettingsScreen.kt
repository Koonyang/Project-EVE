package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.SecureSettings
import eve.core.PRESETS

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(settings: SecureSettings, onSaved: () -> Unit, modifier: Modifier = Modifier) {
    var baseUrl by remember { mutableStateOf(settings.baseUrl) }
    var model by remember { mutableStateOf(settings.model) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var tts by remember { mutableStateOf(settings.ttsEnabled) }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("AI 서비스 프리셋")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.forEach { p ->
                OutlinedButton(onClick = {
                    baseUrl = p.baseUrl
                    model = p.defaultModel
                }) { Text(p.name) }
            }
        }
        OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(),
            label = { Text("서버 주소 (Base URL)") }, singleLine = true)
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(),
            label = { Text("모델 이름") }, singleLine = true)
        OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(),
            label = { Text("API 키") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("답변 소리내어 읽기", Modifier.weight(1f))
            Switch(tts, { tts = it })
        }
        Button(onClick = {
            settings.baseUrl = baseUrl
            settings.model = model
            settings.apiKey = apiKey
            settings.ttsEnabled = tts
            onSaved()
        }, modifier = Modifier.fillMaxWidth()) { Text("저장") }
    }
}
