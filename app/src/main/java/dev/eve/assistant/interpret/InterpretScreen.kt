package dev.eve.assistant.interpret

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.ui.EveBgBrush
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.EveIcons
import eve.core.interpret.InterpretError
import eve.core.interpret.InterpretLang
import eve.core.interpret.InterpretState
import eve.core.interpret.InterpretUi
import eve.core.interpret.Phase
import eve.core.interpret.Side

@Composable
fun InterpretScreen(controller: InterpretController, settings: SecureSettings, onClose: () -> Unit) {
    val state by controller.state.collectAsState()
    var editing by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf(!settings.interpretNoticeSeen) }

    Column(Modifier.fillMaxSize().background(EveBgBrush).safeDrawingPadding().padding(horizontal = 16.dp)) {
        // 마주 앉은 상대가 읽도록 뒤집는다.
        Half(state, Side.OTHER, controller::tap, onEdit = null, Modifier.weight(1f).rotate(180f))
        MiddleBar(state, controller, onClose)
        Half(state, Side.ME, controller::tap, onEdit = { editing = it }, Modifier.weight(1f))
    }

    editing?.let { original ->
        var text by remember(original) { mutableStateOf(original) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("내 말 고치기") },
            text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = { controller.edit(text); editing = null }, enabled = text.isNotBlank()) { Text("다시 번역") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("취소") } },
        )
    }
    if (notice) {
        val done = { settings.interpretNoticeSeen = true; notice = false }
        AlertDialog(
            onDismissRequest = done,
            title = { Text("대화 통역") },
            text = {
                Text("말한 내용은 번역하려고 AI 서버로, 읽어 줄 문장은 음성 서버로 보내요. 대화는 저장하지 않고 화면을 닫으면 사라져요.")
            },
            confirmButton = { TextButton(onClick = done) { Text("알겠어요") } },
        )
    }
}

@Composable
private fun MiddleBar(state: InterpretState, controller: InterpretController, onClose: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            TextButton(onClick = { menu = true }) { Text("한국어 ↔ ${state.other.label} ▾", color = EveColors.Text) }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                InterpretLang.entries.filter { it != InterpretLang.KO }.forEach { l ->
                    DropdownMenuItem(text = { Text(l.label) }, onClick = { menu = false; controller.switchTo(l) })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { controller.setSpeak(!state.speakOn) }) {
            Text(if (state.speakOn) "읽어주기 켬" else "읽어주기 끔", color = if (state.speakOn) EveColors.Text else EveColors.SubText)
        }
        IconButton(onClick = onClose) { Icon(EveIcons.Close, "통역 닫기", tint = EveColors.Text) }
    }
}

/** 한 사람 몫의 화면: 상대 말의 번역을 크게, 내가 한 말은 작게. */
@Composable
private fun Half(state: InterpretState, side: Side, onTap: (Side) -> Unit, onEdit: ((String) -> Unit)?, modifier: Modifier) {
    val lang = if (side == Side.ME) InterpretLang.KO else state.other
    val incoming = state.turns.lastOrNull { it.from != lang }
    val mine = state.turns.lastOrNull { it.from == lang }
    val translating = state.phase == Phase.TRANSLATING && state.side == side
    val scroll = rememberScrollState()
    LaunchedEffect(incoming) { scroll.scrollTo(0) }

    Column(modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                incoming?.translated.orEmpty(),
                Modifier.verticalScroll(scroll),
                style = MaterialTheme.typography.headlineMedium,
                // 내가 그 뒤에 말했으면 지난 말이니 흐리게.
                color = if (state.turns.lastOrNull() === incoming) EveColors.Text else EveColors.SubText,
                textAlign = TextAlign.Center,
            )
        }
        val own = if (translating) state.source else mine?.source.orEmpty()
        if (own.isNotEmpty()) {
            Text(
                own,
                Modifier
                    .padding(vertical = 8.dp)
                    .then(if (onEdit != null && !translating) Modifier.clickable(onClickLabel = "내 말 고치기") { onEdit(own) } else Modifier),
                style = MaterialTheme.typography.bodyMedium,
                color = EveColors.SubText,
                maxLines = 3,
                textAlign = TextAlign.Center,
            )
        }
        val error = state.error?.takeIf { state.side == side }
        if (error != null) Text(errorText(error, lang.ui), Modifier.padding(bottom = 8.dp), color = EveColors.Error, textAlign = TextAlign.Center)
        MicButton(state, side, lang.ui) { onTap(side) }
    }
}

@Composable
private fun MicButton(state: InterpretState, side: Side, ui: InterpretUi, onClick: () -> Unit) {
    val active = state.side == side
    val listening = active && state.phase == Phase.LISTENING
    // 누가 말하든 진행 중이면 어느 쪽을 눌러도 멈춘다.
    val stops = state.phase != Phase.IDLE
    val label = when {
        !stops -> ui.tapToSpeak
        !active -> ui.stop
        state.phase == Phase.PREPARING -> ui.preparing
        listening -> ui.listening
        state.phase == Phase.TRANSLATING -> ui.translating
        else -> ui.stop
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(28.dp),
        color = if (listening) EveColors.Accent else EveColors.Card,
        contentColor = if (listening) EveColors.Bg else EveColors.Text,
        border = BorderStroke(1.dp, if (listening) EveColors.Accent else EveColors.Line),
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            Icon(if (stops) EveIcons.Stop else EveIcons.Mic, if (stops) ui.stop else null, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private fun errorText(e: InterpretError, ui: InterpretUi) = when (e) {
    InterpretError.NOT_HEARD -> ui.notHeard
    InterpretError.CANNOT_LISTEN -> ui.cannotListen
    InterpretError.NETWORK -> ui.network
    InterpretError.QUOTA -> ui.quota
    InterpretError.FAILED -> ui.failed
}
