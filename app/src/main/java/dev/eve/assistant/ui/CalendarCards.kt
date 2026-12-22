package dev.eve.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import dev.eve.assistant.EveApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 빌레가 바꾼 일정(아직 확인 안 한 것)과 참석자 일정 대기 목록. */
@Composable
fun CalendarCards(app: EveApp, modifier: Modifier = Modifier) {
    // 잠금 화면(핸즈프리·비서 창)에서는 일정 내용·처리 버튼을 보이지 않는다.
    if (LocalContext.current.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return
    val journal by app.calendarJournal.state.collectAsState()
    var seenAt by remember { mutableLongStateOf(app.settings.calendarSeenAt) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val fresh = journal.changes.filter { it.at > seenAt }.takeLast(3)
    if (fresh.isEmpty() && journal.pending.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        journal.pending.forEach { op ->
            CalCard("확인이 필요한 일정 변경", op.summary + "\n참석자에게 알림이 갈 수 있어요") {
                EveOutlineButton(onClick = { app.calendarActions.dropPending(op.id) }, shape = RoundedCornerShape(14.dp)) { Text("취소") }
                EveButton(onClick = {
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) { app.calendarActions.applyPending(op) }
                        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                    }
                }, shape = RoundedCornerShape(14.dp)) { Text("처리") }
            }
        }
        if (fresh.isNotEmpty()) {
            CalCard("빌레가 바꾼 일정", fresh.joinToString("\n") { it.summary }) {
                fresh.lastOrNull()?.let { last ->
                    EveOutlineButton(onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { app.calendarActions.undo(last.at) }
                            Toast.makeText(ctx, if (ok) "되돌렸어" else "되돌리지 못했어", Toast.LENGTH_SHORT).show()
                        }
                    }, shape = RoundedCornerShape(14.dp)) { Text("마지막 것 되돌리기") }
                }
                EveButton(onClick = {
                    val now = System.currentTimeMillis()
                    app.settings.calendarSeenAt = now
                    seenAt = now
                }, shape = RoundedCornerShape(14.dp)) { Text("확인") }
            }
        }
    }
}

@Composable
private fun CalCard(title: String, detail: String, buttons: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = EveColors.Card, border = BorderStroke(1.dp, EveColors.Line)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { buttons() }
        }
    }
}
