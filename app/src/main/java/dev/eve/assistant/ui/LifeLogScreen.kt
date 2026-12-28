package dev.eve.assistant.ui

import android.app.KeyguardManager
import android.content.Intent
import android.provider.Settings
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
import dev.eve.assistant.aware.EveNotificationListener
import eve.core.life.LifeBook
import eve.core.life.LifeDesk
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.life.LifeText
import eve.core.life.PayDesk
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
            item { PayLogSection(app, book) { id, yes -> save({}) { app.payLog.answer(id, yes) } } }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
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
        if (book == null || book != LifeBook()) item { TextButton(onClick = { error = null; wiping = true }) { Text("모두 지우기") } }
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
            text = { Text(error ?: "폰의 기록과 가게별 분류, 확인할 결제를 모두 지워요. 서버에 있는 예전 백업에는 남아 있고, 새 백업이 쌓이면 오래된 것부터 지워져요.") },
            confirmButton = { TextButton(onClick = { save({ wiping = false }) { store.replace(LifeBook()); app.payLog.startOver() } }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { wiping = false }) { Text("취소") } },
        )
    }
}

/** 결제 문자 자동 기록: 켜고 끄기, 확인할 결제, 바로 적는 번호. */
@Composable
private fun PayLogSection(app: EveApp, book: LifeBook, onAnswer: (id: String, yes: Boolean) -> Unit) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(app.payLog.enabled) }
    var consent by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(EveNotificationListener.isEnabled(ctx)) }
    var senders by remember(book) { mutableStateOf(app.settings.payLogSenders) }
    LifecycleResumeEffect(Unit) { listening = EveNotificationListener.isEnabled(ctx); onPauseOrDispose { } }
    fun openAccess() = runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleRow("결제 문자 자동 기록", "카드·휴대폰 결제 문자가 오면 바로 적어요. 헷갈리면 물어봐요.", on) { if (it) consent = true else { app.payLog.enabled = false; on = false } }
        if (on && !listening) TextButton(onClick = { openAccess() }) { Text("알림 접근이 꺼져서 적지 못하고 있어요. 켜기", color = MaterialTheme.colorScheme.error) }
        if (book.asks.isNotEmpty()) Text("확인할 결제 ${book.asks.size}", style = MaterialTheme.typography.titleSmall)
        book.asks.sortedByDescending { it.at }.forEach { a ->
            val q = PayDesk.question(book, a)
            Text(q.title)
            Text(q.text, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            Row {
                q.yes?.let { TextButton(onClick = { onAnswer(a.id, true) }) { Text(it) } }
                TextButton(onClick = { onAnswer(a.id, false) }) { Text(q.no) }
            }
        }
        if (on) senders.sorted().forEach { n ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("바로 적는 번호 $n", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { app.settings.payLogSenders -= n; senders = app.settings.payLogSenders }) { Text("빼기") }
            }
        }
        HorizontalDivider(color = EveColors.Line)
    }
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        title = { Text("결제 문자 자동 기록") },
        text = { Text("지금부터 오는 문자 알림에서 결제 문자를 폰 안에서 읽어요. 날짜·가게·금액·분류만 암호화해 남기고, 문자 원문은 저장하거나 AI로 보내지 않아요. 백업을 켰다면 다른 기록처럼 암호화해 함께 백업해요.") },
        confirmButton = { TextButton(onClick = { app.payLog.enabled = true; on = true; consent = false; if (!listening) openAccess() }) { Text("켜기") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("취소") } },
    )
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
