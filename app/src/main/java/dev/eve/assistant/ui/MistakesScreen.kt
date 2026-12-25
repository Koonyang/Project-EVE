package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.MistakeStore
import eve.core.feedback.Mistakes

/** 틀린 답 모음: 보기·복사·지우기. 폰 밖으로 보내지 않는다. */
@Composable
fun MistakesScreen(store: MistakeStore, modifier: Modifier = Modifier) {
    val book by store.book.collectAsState()
    val clipboard = LocalClipboardManager.current
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(
                "답 아래 '틀렸어요'를 누르거나 \"아니 8시라니까\"처럼 고쳐 말하면 여기 모여요. 최근 ${Mistakes.KEEP}개까지 폰에만 암호화해 두고 " +
                    "자동으로 보내지 않아요. 복사할 때 전화번호는 가리지만 이름과 문자 내용은 그대로 나오니, 붙여 넣기 전에 확인해 주세요.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (book.items.isEmpty()) {
            item { Text("아직 모은 답이 없어요.") }
            return@LazyColumn
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(Mistakes.format(book.items))) }) {
                    Text("모두 복사 (${book.items.size})")
                }
                OutlinedButton(onClick = { store.clear() }) { Text("모두 지우기") }
            }
        }
        items(book.items, key = { it.id }) { m ->
            Column {
                HorizontalDivider(color = EveColors.Line)
                SelectionContainer { Text(Mistakes.format(listOf(m)), style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { store.remove(m.id) }) { Text("지우기") }
            }
        }
    }
}
