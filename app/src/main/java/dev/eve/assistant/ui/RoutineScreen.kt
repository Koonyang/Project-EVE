package dev.eve.assistant.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import eve.core.routine.label
import java.util.UUID
import kotlinx.coroutines.launch

/** 편집 중인 루틴. 녹화하러 다른 앱에 다녀와도 유지되도록 화면 밖에 둔다. */
private object RoutineDraft {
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
fun RoutineScreen(repo: RoutineRepository, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(EveAccessibilityService.isEnabled(ctx)) }
    LifecycleResumeEffect(Unit) {
        enabled = EveAccessibilityService.isEnabled(ctx)
        onPauseOrDispose { }
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!enabled) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("루틴을 쓰려면 접근성 권한이 필요해요.", style = MaterialTheme.typography.titleSmall)
                    Text("접근성 메뉴에서 빌레가 회색으로 막혀 있으면, 먼저 앱 정보 → ⋮ → '제한된 설정 허용'을 눌러 주세요.")
                    Button({ openAccessibility(ctx) }, Modifier.fillMaxWidth()) { Text("접근성 설정 열기") }
                }
            }
        }
        val draft = RoutineDraft.draft
        if (draft == null) RoutineList(repo, enabled) else RoutineEditor(repo, draft, enabled)
    }
}

@Composable
private fun RoutineList(repo: RoutineRepository, enabled: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by repo.routines.collectAsState()
    if (list.isEmpty()) Text("아직 루틴이 없어요. 자주 가는 앱 화면을 한 번 녹화해 두면 말로 바로 갈 수 있어요.")
    list.forEach { r ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        Text("${appLabel(ctx, r.packageName)} · ${r.steps.size}단계", style = MaterialTheme.typography.bodySmall)
                        Text("부르는 말: ${r.triggers.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(enabled = enabled, onClick = {
                        scope.launch {
                            val msg = when (val res = RoutinePlayer(ctx).play(r)) {
                                PlayResult.Ok -> "${r.name} 화면 열었어요"
                                is PlayResult.Failed -> "${res.step}단계 '${res.label}'을 못 찾았어요. 다시 녹화해 주세요"
                                PlayResult.ServiceOff -> "접근성 권한이 꺼져 있어요"
                                PlayResult.AppMissing -> "앱이 설치되어 있지 않아요"
                            }
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    }) { Text("▶ 테스트") }
                    TextButton(onClick = { RoutineDraft.draft = r }) { Text("✎") }
                }
            }
        }
    }
    Button(onClick = { RoutineDraft.draft = Routine(UUID.randomUUID().toString(), "", emptyList(), "", emptyList()) },
        modifier = Modifier.fillMaxWidth()) { Text("+ 새 루틴") }
}

@Composable
private fun RoutineEditor(repo: RoutineRepository, draft: Routine, enabled: Boolean) {
    val ctx = LocalContext.current
    var name by remember(draft.id) { mutableStateOf(draft.name) }
    var triggers by remember(draft.id) { mutableStateOf(draft.triggers.joinToString(", ")) }
    var pkg by remember(draft.id) { mutableStateOf(draft.packageName) }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val apps = remember { launcherApps(ctx) }

    fun current() = draft.copy(
        name = name.trim(),
        triggers = triggers.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        packageName = pkg,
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

    Text("단계", style = MaterialTheme.typography.titleMedium)
    if (draft.steps.isEmpty()) Text("녹화를 시작하면 앱이 처음 화면부터 열려요. 가고 싶은 화면까지 눌러 가다가 위쪽의 '■ 완료'를 누르세요.")
    draft.steps.forEachIndexed { i, step ->
        if (editing == i) {
            var text by remember(i) { mutableStateOf(step.label()) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("버튼 글자") }, singleLine = true)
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
        Button(onClick = {
            val r = current()
            when {
                r.name.isEmpty() -> Toast.makeText(ctx, "이름을 입력해 주세요", Toast.LENGTH_SHORT).show()
                r.packageName.isEmpty() -> Toast.makeText(ctx, "시작 앱을 골라 주세요", Toast.LENGTH_SHORT).show()
                r.steps.isEmpty() -> Toast.makeText(ctx, "먼저 녹화해 주세요", Toast.LENGTH_SHORT).show()
                else -> {
                    val fixed = if (r.triggers.isEmpty()) r.copy(triggers = listOf(r.name)) else r
                    repo.save(fixed)
                    RoutineDraft.draft = null
                }
            }
        }) { Text("저장") }
    }
    Row {
        TextButton({ RoutineDraft.draft = null }) { Text("나가기") }
        if (repo.routines.value.any { it.id == draft.id }) {
            TextButton({ repo.delete(draft.id); RoutineDraft.draft = null }) { Text("루틴 삭제") }
        }
    }
}

private fun openAccessibility(ctx: Context) {
    ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
