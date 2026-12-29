package dev.eve.assistant.perk

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import dev.eve.assistant.EveApp
import dev.eve.assistant.exec.BarcodeText
import dev.eve.assistant.exec.readBarcode
import dev.eve.assistant.ui.EveTheme
import eve.core.perk.Barcode
import eve.core.perk.Perk
import eve.core.perk.PerkKind
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 다른 앱에서 공유한 사진·스크린샷의 바코드를 혜택 지갑에 넣는다. 사진은 읽고 버린다. */
class ShareBarcodeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        setContent { EveTheme { ShareDialog(application as EveApp, uri, onClose = ::finish) } }
    }
}

private const val MAX_SIDE = 2600

private fun load(context: Context, uri: Uri?): Bitmap? {
    if (uri?.scheme != "content") return null
    return runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > MAX_SIDE) d.setTargetSize((info.size.width.toLong() * MAX_SIDE / long).toInt().coerceAtLeast(1), (info.size.height.toLong() * MAX_SIDE / long).toInt().coerceAtLeast(1))
        }
    }.getOrNull()
}

private sealed interface Look {
    data object Reading : Look
    data object None : Look
    data class Found(val code: Barcode) : Look
}

@Composable
private fun ShareDialog(app: EveApp, uri: Uri?, onClose: () -> Unit) {
    var look by remember { mutableStateOf<Look>(Look.Reading) }
    LaunchedEffect(uri) {
        look = withContext(Dispatchers.Default) { load(app, uri)?.let { b -> b.readBarcode().also { b.recycle() } } }?.let { Look.Found(it) } ?: Look.None
    }
    when (val l = look) {
        Look.Reading -> AlertDialog(onClose, confirmButton = {}, title = { Text("바코드 찾는 중…") })
        Look.None -> AlertDialog(
            onClose, title = { Text("바코드를 못 찾았어요") },
            text = { Text("바코드가 잘리지 않고 크게 나온 사진으로 다시 해 주세요. 설정 > 혜택 지갑에서 번호를 직접 적어도 돼요.") },
            confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
        )
        is Look.Found -> NameDialog(app, l.code, onClose)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NameDialog(app: EveApp, code: Barcode, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(PerkKind.COUPON) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<Perk?>(null) }
    val mine = remember { app.perks.book.value?.perks.orEmpty().filter { !it.expired(LocalDate.now()) }.distinctBy { it.name } }
    if (saved != null) {
        AlertDialog(onClose, title = { Text("저장했어요") }, text = { Text(BarcodeText.CHANGING) }, confirmButton = { TextButton(onClick = onClose) { Text("알겠어요") } })
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("무슨 바코드예요?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(code.label ?: "QR 코드를 읽었어요.")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (mine.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    mine.forEach { p -> FilterChip(name == p.name, { name = p.name; kind = p.kind }, { Text(p.name) }) }
                }
                OutlinedTextField(name, { name = it }, label = { Text("이름") }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PerkKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { app.perks.addCode(name, kind, code, false, null) } }
                        .onSuccess { p ->
                            if (p.changing) saved = p
                            else { app.startActivity(BarcodeActivity.intent(app, p.id)); onClose() }
                        }
                        .onFailure { error = it.message ?: "저장하지 못했어요." }
                }
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("취소") } },
    )
}
