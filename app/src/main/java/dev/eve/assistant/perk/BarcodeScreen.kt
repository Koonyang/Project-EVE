package dev.eve.assistant.perk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import dev.eve.assistant.ui.EveIcons
import eve.core.perk.Barcode
import eve.core.perk.BarcodeDesk
import eve.core.perk.Barcodes
import eve.core.perk.Perk
import eve.core.perk.PerkDesk
import eve.core.perk.PerkKind
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF000000)
private val Faint = Color(0xFF5C5C5C)

/** [id]의 바코드. null이면 목록에서 고르고, 하나뿐이면 바로 띄운다. */
@Composable
fun BarcodeScreen(app: EveApp, id: String?, onPick: (String) -> Unit, onClose: () -> Unit) {
    val book by app.perks.book.collectAsState()
    val all = book?.let { BarcodeDesk.list(it, LocalDate.now()) }.orEmpty()
    val one = if (id != null) book?.perks?.firstOrNull { it.id == id } else all.singleOrNull()?.takeUnless { it.changing }
    val code = one?.code
    // 다 쓴 쿠폰을 지우면 그 쿠폰의 화면이 먼저 사라진다. 거기서 기다리면 닫기까지 취소되니 여기서 기다린다.
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding().padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (code != null) one.name else "바코드", Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onClose) { Icon(EveIcons.Close, "닫기", tint = Ink) }
        }
        when {
            code != null -> Shown(app, one, code, scope, onClose)
            all.isEmpty() -> Text(
                "저장한 바코드가 없어요.\n바코드가 보이는 화면에서 \"이 바코드 저장해 줘\"라고 하거나, 스크린샷을 빌레로 공유해 주세요.",
                Modifier.padding(top = 24.dp), color = Faint,
            )
            else -> Column(Modifier.padding(top = 12.dp).verticalScroll(rememberScrollState())) {
                all.forEach { p ->
                    Column(Modifier.fillMaxWidth().clickable { if (p.changing) { app.controller.showBarcode(p.name); onClose() } else onPick(p.id) }.padding(vertical = 14.dp)) {
                        Text(p.name, color = Ink, style = MaterialTheme.typography.titleMedium)
                        Text(if (p.changing) "앱에서 열기" else p.benefit.ifEmpty { p.kind.label }, color = Faint)
                    }
                    HorizontalDivider(color = Color(0xFFE2E2E2))
                }
            }
        }
    }
}

@Composable
private fun Shown(app: EveApp, p: Perk, code: Barcode, scope: CoroutineScope, onClose: () -> Unit) {
    var sure by remember(p.id) { mutableStateOf(false) }
    var error by remember(p.id) { mutableStateOf<String?>(null) }
    val today = LocalDate.now()
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        BarcodeImage(code, Modifier.fillMaxWidth().height(if (code.flat) 180.dp else 300.dp))
        code.label?.let { Text(it, Modifier.padding(top = 14.dp), color = Ink, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        Spacer(Modifier.height(24.dp))
        if (p.benefit.isNotEmpty()) Text(PerkDesk.line(p, today).removePrefix("${p.name}: "), color = Faint, textAlign = TextAlign.Center)
        if (p.expired(today)) Text("이미 끝난 혜택이에요", color = Color(0xFFB3261E))
        error?.let { Text(it, color = Color(0xFFB3261E)) }
        if (p.kind == PerkKind.COUPON) Button(
            onClick = {
                if (!sure) sure = true else scope.launch {
                    error = runCatching { withContext(Dispatchers.IO) { app.perks.edit { PerkDesk.remove(it, p.id) to Unit } } }
                        .fold({ onClose(); null }, { it.message ?: "지우지 못했어요." })
                }
            },
            Modifier.padding(top = 24.dp).heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White),
        ) { Text(if (sure) "한 번 더 누르면 지워요" else "썼어요") }
    }
}

/** 칸 너비를 딱 떨어지는 픽셀로 맞춰야 계산대에서 잘 찍힌다. */
@Composable
fun BarcodeImage(code: Barcode, modifier: Modifier = Modifier) {
    val grid = remember(code) { Barcodes.grid(code) } ?: return Text("바코드를 그리지 못했어요.", modifier, color = Ink)
    Canvas(modifier.semantics { contentDescription = "바코드" }) {
        val quiet = if (code.flat) FLAT_QUIET else SQUARE_QUIET
        val fitW = (size.width / (grid.width + quiet)).toInt()
        val k = (if (code.flat) fitW else minOf(fitW, (size.height / (grid.height + quiet)).toInt())).coerceAtLeast(1).toFloat()
        val tall = if (code.flat) size.height else k
        val left = ((size.width - grid.width * k) / 2).toInt().toFloat()
        val top = ((size.height - grid.height * tall) / 2).toInt().toFloat()
        for (y in 0 until grid.height) {
            var x = 0
            while (x < grid.width) {
                if (!grid.dark[y * grid.width + x]) { x++; continue }
                val from = x
                while (x < grid.width && grid.dark[y * grid.width + x]) x++
                drawRect(Ink, Offset(left + from * k, top + y * tall), Size((x - from) * k, tall))
            }
        }
    }
}

/** 양옆 여백(칸 수). 화면 자체의 흰 여백이 더해진다. */
private const val FLAT_QUIET = 8
private const val SQUARE_QUIET = 4
