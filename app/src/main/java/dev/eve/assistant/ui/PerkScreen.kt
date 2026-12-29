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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.perk.BarcodeActivity
import eve.core.perk.BarcodeDesk
import eve.core.perk.Barcodes
import eve.core.perk.Perk
import eve.core.perk.PerkBook
import eve.core.perk.PerkDesk
import eve.core.perk.PerkKind
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 혜택 지갑: 저장한 쿠폰·멤버십·카드 보기, 고치기, 주문 화면 알림 켜고 끄기. */
@Composable
fun PerkScreen(app: EveApp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    fun isLocked() = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
    var locked by remember { mutableStateOf(isLocked()) }
    var access by remember { mutableStateOf(EveAccessibilityService.isEnabled(ctx)) }
    LifecycleResumeEffect(Unit) { locked = isLocked(); access = EveAccessibilityService.isEnabled(ctx); onPauseOrDispose { } }
    if (locked) {
        Text("잠금을 풀면 볼 수 있어요.", modifier)
        return
    }

    val book by app.perks.book.collectAsState()
    val scope = rememberCoroutineScope()
    var aware by remember { mutableStateOf(app.settings.perkAwareEnabled) }
    var editing by remember { mutableStateOf<Perk?>(null) }
    var restarting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    /** 저장까지 끝나야 닫는다. */
    fun save(then: () -> Unit, block: () -> Unit) {
        scope.launch {
            error = runCatching { withContext(Dispatchers.IO) { block() } }.fold({ then(); null }, { it.message ?: "저장하지 못했어요." })
        }
    }

    val today = LocalDate.now()
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ToggleRow("주문 화면에서 알려주기", "쇼핑·배달 앱의 주문 화면이 뜨면 쓸 수 있는 혜택을 보여 줘요. 화면은 폰 안에서만 보고 AI로 보내지 않아요.", aware) {
                app.settings.perkAwareEnabled = it; aware = it
            }
            if (aware && !access) TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }) {
                Text("접근성이 꺼져서 주문 화면을 못 봐요. 켜기", color = MaterialTheme.colorScheme.error)
            }
            HorizontalDivider(color = EveColors.Line)
        }
        val b = book
        if (b == null) {
            item {
                Text("혜택 파일을 열 수 없어요. 엑시옴의 백업에서 되돌리거나 새로 시작해 주세요.", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { error = null; restarting = true }) { Text("새로 시작") }
            }
            return@LazyColumn
        }
        item {
            Text("\"나 KT 멤버십 있어\", \"이 쿠폰 저장해 줘\"처럼 말하면 저장하고, \"편의점인데 뭐 써?\"라고 물으면 골라 줘요. 바코드가 보이는 화면에서 \"이 바코드 저장해 줘\"라고 하거나 스크린샷을 빌레로 공유하면 바코드도 넣어 둬요.",
                style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            TextButton(onClick = { error = null; editing = Perk(UUID.randomUUID().toString(), PerkKind.COUPON, "", "", at = System.currentTimeMillis()) }) { Text("직접 추가") }
            if (b.perks.isEmpty()) Text("저장한 혜택이 없어요.")
        }
        items(b.perks.sortedWith(compareBy({ it.expired(today) }, { it.until ?: "9" }, { it.name })), key = { it.id }) { p ->
            HorizontalDivider(color = EveColors.Line)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${p.kind.label}  ${PerkDesk.line(p, today)}", Modifier.weight(1f).clickable { error = null; editing = p }.padding(vertical = 10.dp),
                    color = if (p.expired(today)) EveColors.SubText else MaterialTheme.colorScheme.onSurface)
                val owner = BarcodeDesk.owner(b, p)
                if (owner != null) TextButton(onClick = {
                    if (owner.changing || owner.code == null) app.controller.showBarcode(owner.name) else ctx.startActivity(BarcodeActivity.intent(ctx, owner.id))
                }) { Text("바코드") }
            }
        }
    }

    editing?.let { p ->
        PerkDialog(p, isNew = book?.perks?.none { it.id == p.id } == true, error, onClose = { editing = null },
            onDelete = { save({ editing = null }) { app.perks.edit { PerkDesk.remove(it, p.id) to Unit } } },
            onSave = { new -> save({ editing = null }) { app.perks.edit { PerkDesk.put(it, PerkDesk.clean(new, today), today) to Unit } } })
    }
    if (restarting) AlertDialog(
        onDismissRequest = { restarting = false },
        title = { Text("혜택 지갑 새로 시작") },
        text = { Text(error ?: "열 수 없는 지갑을 두고 빈 지갑으로 시작해요.") },
        confirmButton = { TextButton(onClick = { save({ restarting = false }) { app.perks.replace(PerkBook()) } }) { Text("새로 시작") } },
        dismissButton = { TextButton(onClick = { restarting = false }) { Text("취소") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PerkDialog(p: Perk, isNew: Boolean, error: String?, onClose: () -> Unit, onDelete: () -> Unit, onSave: (Perk) -> Unit) {
    var kind by remember(p) { mutableStateOf(p.kind) }
    var name by remember(p) { mutableStateOf(p.name) }
    var benefit by remember(p) { mutableStateOf(p.benefit) }
    var places by remember(p) { mutableStateOf(p.places.joinToString(", ")) }
    var until by remember(p) { mutableStateOf(p.until.orEmpty()) }
    var note by remember(p) { mutableStateOf(p.note.orEmpty()) }
    var opens by remember(p) { mutableStateOf(p.app.orEmpty()) }
    val oldNumber = p.code?.text?.filter { it.code in 32..126 }.orEmpty()
    var number by remember(p) { mutableStateOf(oldNumber) }
    var changing by remember(p) { mutableStateOf(p.changing) }
    var wrong by remember(p) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (isNew) "혜택 추가" else "혜택 고치기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PerkKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) }
                }
                OutlinedTextField(name, { name = it }, label = { Text("이름") }, singleLine = true)
                OutlinedTextField(benefit, { benefit = it }, label = { Text("혜택 (예: 10% 할인 최대 5천 원)") })
                OutlinedTextField(places, { places = it }, label = { Text("쓸 곳 (비우면 어디서나)") })
                OutlinedTextField(until, { until = it }, label = { Text("마지막 날 (2026-12-31)") }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text("확인할 조건") })
                OutlinedTextField(opens, { opens = it }, label = { Text("여는 앱") }, singleLine = true)
                OutlinedTextField(number, { number = it; wrong = false }, label = { Text("바코드 번호") }, singleLine = true, isError = wrong,
                    supportingText = if (wrong) { { Text("영어·숫자 4자리 이상이어야 해요.") } } else null)
                FilterChip(changing, { changing = !changing }, { Text("번호가 바뀌는 바코드") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val code = when { number == oldNumber -> p.code; number.isBlank() -> null; else -> Barcodes.typed(number) }
                if (code == null && number.isNotBlank()) wrong = true
                else onSave(p.copy(kind = kind, name = name, benefit = benefit, places = places.split(','), until = until, note = note, app = opens, code = code, changing = changing))
            }) { Text("저장") }
        },
        dismissButton = { Row { if (!isNew) TextButton(onClick = onDelete) { Text("지우기") }; TextButton(onClick = onClose) { Text("취소") } } },
    )
}
