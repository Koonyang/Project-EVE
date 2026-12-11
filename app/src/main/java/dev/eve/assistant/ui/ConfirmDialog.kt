package dev.eve.assistant.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.eve.assistant.exec.ConfirmGate

@Composable
fun ConfirmDialog(gate: ConfirmGate) {
    val req by gate.pending.collectAsState()
    val r = req ?: return
    AlertDialog(
        onDismissRequest = { gate.answer(false) },
        title = { Text(r.title) },
        text = { Text(r.detail) },
        confirmButton = { TextButton(onClick = { gate.answer(true) }) { Text("실행") } },
        dismissButton = { TextButton(onClick = { gate.answer(false) }) { Text("취소") } },
    )
}
