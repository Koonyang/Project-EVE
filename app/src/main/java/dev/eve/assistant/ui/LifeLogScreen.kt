package dev.eve.assistant.ui

import android.app.KeyguardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import dev.eve.assistant.EveApp
import eve.core.life.LifeBook
import eve.core.life.LifeDesk
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.life.LifeText
import eve.core.life.SpendCategory
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 생활 기록: 달마다 합계와 내역. 말로 잘못 적은 것을 눈으로 보고 고치는 곳. */
@Composable
fun LifeLogScreen(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    fun isLocked() = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
    var locked by remember { mutableStateOf(isLocked()) }
    LifecycleResumeEffect(Unit) { locked = isLocked(); onPauseOrDispose { } }
    if (locked) {
        Text("잠금을 풀면 볼 수 있어요.", modifier)
        return
    }

    val store = app.lifeLog
    val loaded by store.book.collectAsState()
    val scope = rememberCoroutineScope()
    var month by remember { mutableStateOf(YearMonth.now()) }
    var editing by remember { mutableStateOf<LifeEntry?>(null) }
    var wiping by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    /** 저장까지 끝나야 닫는다. */
    fun save(then: () -> Unit, block: () -> Unit) {
        scope.launch {
            error = runCatching { withContext(Dispatchers.IO) { block() } }.fold({ then(); null }, { it.message ?: "저장하지 못했어요." })
        }
    }

    val book = loaded
    val shown = remember(book, month) {
        book?.entries.orEmpty().filter { YearMonth.from(it.day) == month }.sortedWith(compareByDescending<LifeEntry> { it.date }.thenByDescending { it.at })
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (book == null) {
            item { Text("기록 파일을 열 수 없어요. 엑시옴의 백업에서 되돌려 주세요. 그때까지 새로 적지 않아요.", color = MaterialTheme.colorScheme.error) }
        } else {
            item {
                Text("\"점심 9천 원\", \"몸무게 70\"처럼 말하면 적어요. 폰에 암호화해 두고, 항목을 누르면 고칠 수 있어요.",
                    style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { month = month.minusMonths(1) }) { Text("이전 달") }
                    Text("${month.year}년 ${month.monthValue}월", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { month = month.plusMonths(1) }, enabled = month < YearMonth.now()) { Text("다음 달") }
                }
                val spent = shown.filter { it.kind == LifeKind.SPEND }
                if (spent.isNotEmpty()) {
                    Text("지출 ${LifeText.won(spent.sumOf { it.value })} · ${spent.size}건", style = MaterialTheme.typography.titleMedium)
                    Text(spent.groupBy { it.category }.map { (c, es) -> (c?.label ?: "기타") to es.sumOf { it.value } }
                        .sortedByDescending { it.second }.joinToString(" · ") { "${it.first} ${LifeText.won(it.second)}" }, style = MaterialTheme.typography.bodySmall)
                }
                if (shown.isEmpty()) Text("이 달에는 기록이 없어요.")
            }
            items(shown, key = { it.id }) { e ->
                Column(Modifier.fillMaxWidth().clickable { error = null; editing = e }) {
                    HorizontalDivider(color = EveColors.Line)
                    Row(Modifier.padding(vertical = 10.dp)) {
                        Text("${e.day.monthValue}/${e.day.dayOfMonth}  ${e.name}", Modifier.weight(1f))
                        Text(listOfNotNull(e.category?.label, LifeText.value(e)).joinToString("  "))
                    }
                }
            }
        }
        if (book == null || book.entries.isNotEmpty()) item { TextButton(onClick = { error = null; wiping = true }) { Text("모두 지우기") } }
    }

    editing?.let { e ->
        EditDialog(e, error, onClose = { editing = null },
            onDelete = { save({ editing = null }) { store.remove(e.id) } },
            onSave = { value, name, cat, date ->
                save({ editing = null }) {
                    val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: throw IllegalArgumentException("날짜는 2026-12-28처럼 적어 주세요.")
                    store.put(LifeDesk.changed(e, value, name, cat, day.toString(), LocalDate.now()))
                }
            })
    }
    if (wiping) {
        AlertDialog(
            onDismissRequest = { wiping = false },
            title = { Text("생활 기록 모두 지우기") },
            text = { Text(error ?: "폰의 기록을 모두 지워요. 서버에 있는 예전 백업에는 남아 있고, 새 백업이 쌓이면 오래된 것부터 지워져요.") },
            confirmButton = { TextButton(onClick = { save({ wiping = false }) { store.replace(LifeBook()) } }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { wiping = false }) { Text("취소") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDialog(
    e: LifeEntry, error: String?, onClose: () -> Unit, onDelete: () -> Unit,
    onSave: (value: String?, name: String, category: SpendCategory?, date: String) -> Unit,
) {
    val original = LifeText.value(e).removePrefix("-")
    var value by remember(e) { mutableStateOf(original) }
    var name by remember(e) { mutableStateOf(e.name) }
    var date by remember(e) { mutableStateOf(e.date) }
    var category by remember(e) { mutableStateOf(e.category) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (e.value < 0) "환불 고치기" else "기록 고치기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("이름") }, singleLine = true)
                OutlinedTextField(value, { value = it }, label = { Text(if (e.kind == LifeKind.SPEND) "금액" else "값") }, singleLine = true)
                OutlinedTextField(date, { date = it }, label = { Text("날짜") }, singleLine = true)
                if (e.kind == LifeKind.SPEND) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpendCategory.entries.forEach { c -> FilterChip(category == c, { category = c }, { Text(c.label) }) }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(value.takeIf { it != original }, name, category, date) }) { Text("저장") } },
        dismissButton = { Row { TextButton(onClick = onDelete) { Text("지우기") }; TextButton(onClick = onClose) { Text("취소") } } },
    )
}
