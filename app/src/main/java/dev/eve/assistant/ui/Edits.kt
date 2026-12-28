package dev.eve.assistant.ui

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/** [저장]을 눌러야 반영되는 글자 칸 하나. 스위치·선택은 바로 저장하므로 쓰지 않는다. */
class TextEdit(initial: String) {
    var text by mutableStateOf(initial)
    private var saved by mutableStateOf(initial)
    val changed: Boolean get() = text.trim() != saved.trim()

    /** 저장했다. [stored]는 실제로 저장된 값(비우면 기본값으로 돌아가는 칸이 있다). */
    fun saved(stored: String) { text = stored; saved = stored }
}

/** 지금 화면의 글자 칸들. 저장 안 한 것이 있으면 나가기 전에 묻는다([SettingsHost]). */
class Edits {
    private val list = mutableStateListOf<TextEdit>()
    val dirty: Boolean get() = list.any { it.changed }
    fun add(e: TextEdit) { list += e }
    fun remove(e: TextEdit) { list -= e }
}

val LocalEdits = staticCompositionLocalOf { Edits() }

@Composable
fun rememberTextEdit(initial: String): TextEdit {
    val edits = LocalEdits.current
    val e = remember { TextEdit(initial) }
    DisposableEffect(edits, e) {
        edits.add(e)
        onDispose { edits.remove(e) }
    }
    return e
}

/** 글자 칸 저장 버튼. 바뀐 게 있을 때만 눌린다. */
@Composable
fun SaveButton(vararg fields: TextEdit, onSave: () -> Unit) {
    val ctx = LocalContext.current
    EveButton(
        onClick = { onSave(); Toast.makeText(ctx, "저장했어요", Toast.LENGTH_SHORT).show() },
        enabled = fields.any { it.changed },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("저장") }
}

@Composable
fun LeaveDialog(onLeave: () -> Unit, onStay: () -> Unit) = AlertDialog(
    onDismissRequest = onStay,
    title = { Text("저장하지 않고 나갈까요?") },
    text = { Text("바꾼 내용이 아직 저장되지 않았어요.") },
    confirmButton = { TextButton(onClick = onLeave) { Text("그냥 나가기") } },
    dismissButton = { TextButton(onClick = onStay) { Text("계속 고치기") } },
)
