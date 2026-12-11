package dev.eve.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eve.core.ConfirmGate

/**
 * 문자·전화 확인 카드. 별도 창(Dialog)을 띄우지 않고 화면 안에 그린다.
 * 어시스턴트 세션 창에서는 Dialog 창을 만들 수 없기 때문.
 */
@Composable
fun ConfirmCard(gate: ConfirmGate, modifier: Modifier = Modifier) {
    val req by gate.pending.collectAsState()
    val r = req ?: return
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = EveColors.Card,
        border = BorderStroke(1.dp, EveColors.Line),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(r.title, style = MaterialTheme.typography.titleSmall)
            Text(r.detail, color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                TextButton(onClick = { gate.answer(false) }) { Text("취소", color = EveColors.SubText) }
                Button(
                    onClick = { gate.answer(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = EveColors.Accent, contentColor = EveColors.Text),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("실행") }
            }
        }
    }
}
