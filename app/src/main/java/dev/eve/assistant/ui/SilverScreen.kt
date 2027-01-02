package dev.eve.assistant.ui

import android.graphics.ImageDecoder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import dev.eve.assistant.game.ScreenText
import dev.eve.assistant.game.Silver
import eve.core.game.SilverText
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 실버 팰리스: 화면 읽기 켜기, 지금 값, 잘 읽는지 시험. */
@Composable
fun SilverSettings(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by app.silver.state.collectAsState()
    val log by app.silver.log.collectAsState()
    var on by remember { mutableStateOf(app.settings.silverWatchEnabled) }
    var test by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val access = remember(tick) { EveAccessibilityService.instance != null }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            test = "읽는 중…"
            test = runCatching {
                val image = withContext(Dispatchers.IO) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
                }
                try { Silver.describe(ScreenText.lines(image)) } finally { image.recycle(); ScreenText.close() }
            }.getOrElse { "사진을 읽지 못했어요(${it.javaClass.simpleName})" }
        }
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToggleRow("화면에서 게이지 읽기", "이 폰에서 실버 팰리스를 하는 동안만 5초마다 화면을 찍어 기력과 자유 일정표를 읽어요. 둘 다 20 이하인 걸 보면 게임을 다시 열 때까지 쉬어요. 그동안 배터리를 조금 더 써요.", on) { on = it; app.settings.silverWatchEnabled = it }
        Text("사진은 폰 안에서 읽고 바로 버려요. 저장하거나 AI로 보내지 않아요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        if (on && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) Text("• 안드로이드 11부터 쓸 수 있어요.", color = MaterialTheme.colorScheme.error)
        else if (on && !access) Text("• 접근성에서 빌레를 켜야 읽을 수 있어요.", color = MaterialTheme.colorScheme.error)
        Text(SilverText.status(state.values.toList(), System.currentTimeMillis(), ZoneId.systemDefault()))
        Text("틀렸으면 \"실버 팰리스 20 남았어\"라고 말해 주세요. 쓴 뒤 그 숫자가 보이는 화면을 안 거치고 끄면 실제보다 많게 나와요.",
            style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        log?.let { Text("마지막으로 읽은 결과: $it", style = MaterialTheme.typography.bodySmall) }
        EveOutlineButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth()) { Text("스크린샷으로 시험") }
        Text("기력이나 자유 일정표가 보이는 게임 스크린샷을 고르면 제대로 읽는지 바로 볼 수 있어요. 저장된 값은 안 바뀌어요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        if (test.isNotEmpty()) Text(test)
    }
}
