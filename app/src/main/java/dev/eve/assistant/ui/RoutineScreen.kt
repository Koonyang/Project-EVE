package dev.eve.assistant.ui

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.access.PlayResult
import dev.eve.assistant.access.RoutinePlayer
import dev.eve.assistant.routine.RoutineRepository
import eve.core.routine.Routine
import eve.core.routine.RoutineTime
import eve.core.routine.RoutineTimes
import eve.core.routine.label
import java.util.UUID
import kotlinx.coroutines.launch

/** 편집 중인 루틴. 녹화하러 다른 앱에 다녀와도 유지되도록 화면 밖에 둔다. */
internal object RoutineDraft {
    var draft by mutableStateOf<Routine?>(null)
}

private data class AppItem(val label: String, val packageName: String)

private fun launcherApps(ctx: Context): List<AppItem> {
    val pm = ctx.packageManager
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(main, 0)
        .map { AppItem(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .distinctBy { it.packageName }
        .filter { it.packageName != ctx.packageName }
        .sortedBy { it.label }
}

private fun appLabel(ctx: Context, pkg: String): String = runCatching {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

@Composable
fun RoutineEditorScreen(repo: RoutineRepository, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(EveAccessibilityService.isEnabled(ctx)) }
    LifecycleResumeEffect(Unit) {
        enabled = EveAccessibilityService.isEnabled(ctx)
        onPauseOrDispose { }
    }
    val draft = RoutineDraft.draft
    val routines by repo.routines.collectAsState()
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!enabled) {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = EveColors.AccentSoft) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("루틴을 쓰려면 접근성 권한이 필요해요.", style = MaterialTheme.typography.titleSmall)
                    Text("접근성 메뉴에서 빌레가 회색으로 막혀 있으면, 먼저 앱 정보 → ⋮ → '제한된 설정 허용'을 눌러 주세요.",
                        color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium)
                    EveButton({ openAccessibility(ctx) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("접근성 설정 열기") }
                }
            }
        }
        if (draft == null) {
            Text("서랍에서 루틴을 고르거나 새로 만들어 주세요.", color = EveColors.SubText)
        } else {
            if (draft.steps.isNotEmpty() && routines.any { it.id == draft.id }) {
                OutlinedButton(enabled = enabled, onClick = {
                    scope.launch {
                        val msg = when (val res = RoutinePlayer(ctx).play(draft)) {
                            PlayResult.Ok -> "${draft.name} 화면 열었어요"
                            is PlayResult.Failed -> "${res.step}단계 '${res.label}'을 못 찾았어요. 다시 녹화해 주세요"
                            PlayResult.ServiceOff -> "접근성 권한이 꺼져 있어요"
                            PlayResult.AppMissing -> "앱이 설치되어 있지 않아요"
                        }
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    }
                }, shape = RoundedCornerShape(14.dp)) {
                    Icon(EveIcons.Play, null, Modifier.size(18.dp))
                    Text("  테스트 실행")
                }
            }
            RoutineEditor(repo, draft, enabled, onDone)
        }
    }
}

/** 엑시옴 제안으로 새 루틴 시작: 이름·부르는 말·앱만 채우고 녹화는 사용자가. 앱이 없으면 비워 둔다. */
fun startSuggestedRoutine(ctx: Context, name: String, triggers: List<String>, packageName: String?) {
    val pkg = packageName?.takeIf { p -> runCatching { ctx.packageManager.getApplicationInfo(p, 0) }.isSuccess }.orEmpty()
    RoutineDraft.draft = Routine(UUID.randomUUID().toString(), name, triggers, pkg, emptyList())
}

/** 서랍에서 새 루틴 시작. */
fun startNewRoutine() {
    RoutineDraft.draft = Routine(UUID.randomUUID().toString(), "", emptyList(), "", emptyList())
}

@Composable
private fun RoutineEditor(repo: RoutineRepository, draft: Routine, enabled: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember(draft.id) { mutableStateOf(draft.name) }
    var triggers by remember(draft.id) { mutableStateOf(draft.triggers.joinToString(", ")) }
    var pkg by remember(draft.id) { mutableStateOf(draft.packageName) }
    var time by remember(draft.id) { mutableStateOf(draft.time) }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val apps = remember { launcherApps(ctx) }
    val routines by repo.routines.collectAsState()

    fun current() = draft.copy(
        name = name.trim(),
        triggers = triggers.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        packageName = pkg,
        time = time,
    )

    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("이름 (예: 인강)") }, singleLine = true)
    OutlinedTextField(triggers, { triggers = it }, Modifier.fillMaxWidth(), label = { Text("부르는 말, 쉼표로 구분 (예: 인강, 강의)") }, singleLine = true)
    Column {
        OutlinedButton({ menu = true }, Modifier.fillMaxWidth()) {
            Text(if (pkg.isEmpty()) "시작 앱 선택" else "시작 앱: ${appLabel(ctx, pkg)}")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            apps.forEach { a -> DropdownMenuItem(text = { Text(a.label) }, onClick = { pkg = a.packageName; menu = false }) }
        }
    }

    RoutineTimeRow(time) { time = it }

    Text("단계", style = MaterialTheme.typography.titleMedium)
    if (draft.steps.isEmpty()) Text("녹화를 시작하면 앱이 처음 화면부터 열려요. 가고 싶은 화면까지 눌러 가다가 위쪽의 '■ 완료'를 누르세요.")
    draft.steps.forEachIndexed { i, step ->
        if (editing == i) {
            val point = step.level == eve.core.routine.MatchLevel.POINT || step.level == eve.core.routine.MatchLevel.SWIPE
            var text by remember(i) { mutableStateOf(if (point) step.text.orEmpty() else step.label()) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(if (point) "이름(AI 참고용, 동작은 녹화한 위치로)" else "버튼 글자") }, singleLine = true)
                    Row {
                        TextButton({
                            val t = text.trim().ifEmpty { null }
                            val fixed = if (step.text != null || step.contentDesc == null) step.copy(text = t) else step.copy(contentDesc = t)
                            RoutineDraft.draft = current().copy(steps = draft.steps.toMutableList().also { it[i] = fixed })
                            editing = null
                        }) { Text("확인") }
                        TextButton({ editing = null }) { Text("취소") }
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. \"${step.label()}\"", Modifier.weight(1f))
                TextButton({ editing = i }) { Text("✎") }
                TextButton({
                    RoutineDraft.draft = current().copy(steps = draft.steps.filterIndexed { j, _ -> j != i })
                }) { Text("🗑") }
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = enabled && pkg.isNotEmpty(), onClick = {
            val base = current()
            RoutineDraft.draft = base
            val svc = EveAccessibilityService.instance
            val ok = svc?.startRecording(base.packageName) { steps ->
                if (!steps.isNullOrEmpty()) RoutineDraft.draft = base.copy(steps = steps)
            } ?: false
            if (!ok) Toast.makeText(ctx, "녹화를 시작할 수 없어요. 접근성 권한과 앱을 확인해 주세요", Toast.LENGTH_LONG).show()
        }) { Text(if (draft.steps.isEmpty()) "녹화 시작" else "다시 녹화") }
        EveButton(onClick = {
            val r = current()
            when {
                r.name.isEmpty() -> Toast.makeText(ctx, "이름을 입력해 주세요", Toast.LENGTH_SHORT).show()
                r.packageName.isEmpty() -> Toast.makeText(ctx, "시작 앱을 골라 주세요", Toast.LENGTH_SHORT).show()
                r.steps.isEmpty() -> Toast.makeText(ctx, "먼저 녹화해 주세요", Toast.LENGTH_SHORT).show()
                else -> {
                    val fixed = if (r.triggers.isEmpty()) r.copy(triggers = listOf(r.name)) else r
                    repo.save(fixed)
                    RoutineDraft.draft = null
                    onDone()
                }
            }
        }) { Text("저장") }
    }
    Row {
        TextButton({ RoutineDraft.draft = null; onDone() }) { Text("나가기", color = EveColors.SubText) }
        if (routines.any { it.id == draft.id }) {
            TextButton({ repo.delete(draft.id); RoutineDraft.draft = null; onDone() }) { Text("루틴 삭제", color = EveColors.Error) }
        }
    }
}

/** 정한 시각에 할지 물어보기. 고칠 때마다 지금부터 세어, 이미 지난 시각으로는 묻지 않는다. */
@Composable
private fun RoutineTimeRow(time: RoutineTime?, onChange: (RoutineTime?) -> Unit) {
    val ctx = LocalContext.current
    fun put(t: RoutineTime) = onChange(t.copy(since = System.currentTimeMillis()))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("정한 시각에 물어보기", style = MaterialTheme.typography.titleMedium)
            Text("그 시각이 지나고 처음 잠금을 풀 때 할지 물어봐요.", color = EveColors.SubText, style = MaterialTheme.typography.bodySmall)
        }
        Switch(time != null, { on -> if (on) put(RoutineTime(21, 0)) else onChange(null) })
    }
    if (time == null) return
    OutlinedButton({
        TimePickerDialog(ctx, { _, h, m -> put(time.copy(hour = h, minute = m)) }, time.hour, time.minute, false).show()
    }, Modifier.fillMaxWidth()) { Text(RoutineTimes.label(time)) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val days = time.days.ifEmpty { (1..7).toList() }
        listOf(2, 3, 4, 5, 6, 7, 1).forEach { d ->
            FilterChip(d in days, {
                val next = if (d in days) days - d else days + d
                if (next.isNotEmpty()) put(time.copy(days = if (next.size == 7) emptyList() else next.sorted()))
            }, { Text("일월화수목금토"[d - 1].toString()) })
        }
    }
}

private fun openAccessibility(ctx: Context) {
    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
