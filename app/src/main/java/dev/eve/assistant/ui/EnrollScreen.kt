package dev.eve.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.ModelStore
import dev.eve.assistant.voice.SpeakerEngine
import dev.eve.assistant.voice.WakeEngine
import dev.eve.assistant.voice.recordSeconds
import dev.eve.assistant.voice.toUnitFloats
import eve.core.voice.meanEmbedding
import eve.core.voice.pickTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WAKE_TIMES = 5
private val SENTENCES = listOf("오늘 날씨 어때", "엄마한테 문자 보내렴", "내일 아침 일곱 시에 알람 맞춰 주거라")

/** 목소리 등록: 화자 모델 다운로드 → 이름 5회 → 문장 3개 → 저장. */
@Composable
fun EnrollScreen(settings: SecureSettings, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val wakeClips = remember { mutableStateListOf<ShortArray>() }
    val sentenceClips = remember { mutableStateListOf<ShortArray>() }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(-1) }
    var message by remember { mutableStateOf(if (Enrollment.isComplete(ctx)) "등록 완료됨. 다시 녹음하면 덮어써요." else null) }
    val name = settings.assistantName

    fun hasMic() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("목소리 등록", style = MaterialTheme.typography.titleMedium)
        Text("조용한 곳에서 평소 목소리로 녹음해 주세요. 이름 호출과 목소리 인증에 같이 쓰여요.")

        val step = when {
            wakeClips.size < WAKE_TIMES -> "\"$name\" 라고 말하기 (${wakeClips.size + 1}/$WAKE_TIMES) — 버튼 누르고 2초 안에"
            sentenceClips.size < SENTENCES.size -> "이 문장 읽기 (${sentenceClips.size + 1}/${SENTENCES.size}): \"${SENTENCES[sentenceClips.size]}\" — 4초"
            else -> "녹음 끝. 저장을 눌러 주세요."
        }
        Text(step)
        if (progress in 0..100) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

        val recordingDone = wakeClips.size >= WAKE_TIMES && sentenceClips.size >= SENTENCES.size
        Button(
            enabled = !busy && !recordingDone,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (!hasMic()) { message = "마이크 권한이 필요해요. '시작하기'에서 허용해 주세요."; return@Button }
                busy = true
                message = "녹음 중…"
                scope.launch {
                    if (wakeClips.size < WAKE_TIMES) wakeClips += recordSeconds(2.0)
                    else sentenceClips += recordSeconds(4.0)
                    message = null
                    busy = false
                }
            },
        ) { Text("녹음") }

        Button(
            enabled = !busy && recordingDone,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                busy = true
                scope.launch {
                    try {
                        message = "화자 모델 준비 중…"
                        val model = ModelStore.ensureSpeakerModel(ctx) { progress = it }
                        progress = -1
                        message = "분석 중…"
                        withContext(Dispatchers.Default) {
                            WakeEngine(ctx, null).use { w ->
                                val templates = wakeClips.map { clip ->
                                    val (feats, energies) = w.embeddingsOf(clip)
                                    pickTemplate(feats, energies)
                                }
                                Enrollment.saveWake(ctx, templates)
                            }
                            SpeakerEngine(model).use { s ->
                                val embs = (wakeClips + sentenceClips).mapNotNull { s.embed(it.toUnitFloats()) }
                                Enrollment.saveSpeaker(ctx, meanEmbedding(embs))
                            }
                        }
                        message = "등록 완료! 설정에서 이름 호출을 켜 주세요."
                    } catch (e: Exception) {
                        message = "등록 실패: ${e.message}"
                    } finally {
                        progress = -1
                        busy = false
                    }
                }
            },
        ) { Text("저장") }

        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            wakeClips.clear(); sentenceClips.clear(); message = null
        }) { Text("처음부터 다시") }
    }
}
