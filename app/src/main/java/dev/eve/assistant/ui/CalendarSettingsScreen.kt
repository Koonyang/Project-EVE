package dev.eve.assistant.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 캘린더 권한과 빌레가 일정을 넣을 기본 캘린더. */
@Composable
fun CalendarSettings(app: EveApp, modifier: Modifier = Modifier) {
    var granted by remember { mutableStateOf(app.calendar.hasRead() && app.calendar.hasWrite()) }
    var calendars by remember { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
    var selected by remember { mutableLongStateOf(app.settings.calendarId) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = app.calendar.hasRead() && app.calendar.hasWrite()
    }
    LaunchedEffect(granted) {
        if (granted) calendars = withContext(Dispatchers.IO) { runCatching { app.calendar.writableCalendars() }.getOrDefault(emptyList()) }
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "빌레가 일정을 직접 보고, 넣고, 고쳐요. 고치거나 지운 일정은 알림에서 되돌릴 수 있어요. " +
                "다른 사람이 들어 있는 일정은 바로 고치지 않고 확인을 받아요.",
            color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium,
        )
        if (!granted) {
            EveButton(onClick = { launcher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) }) {
                Text("캘린더 권한 허용")
            }
            return@Column
        }
        Text("기본 캘린더", style = MaterialTheme.typography.titleSmall)
        val options = listOf(-1L to "자동 (주 계정 캘린더)") + calendars
        options.forEach { (id, name) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected == id, onClick = { selected = id; app.settings.calendarId = id })
                Text(name, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
