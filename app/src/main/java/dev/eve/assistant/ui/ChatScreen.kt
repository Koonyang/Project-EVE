package dev.eve.assistant.ui

import dev.eve.assistant.voice.MicState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

/** 채팅 화면. onMic가 null이 아니면 마이크 버튼을 표시한다. */
@Composable
fun ChatScreen(
    controller: ChatController,
    modifier: Modifier = Modifier,
    mic: MicState = MicState.OFF,
    onMic: (() -> Unit)? = null,
    axiom: dev.eve.assistant.axiom.AxiomRepository? = null,
    onOpenRoutine: () -> Unit = {},
) {
    val messages by controller.messages.collectAsState()
    val busy by controller.busy.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    val locked by rememberLocked(LocalContext.current)
    val mistakes by controller.mistakes.book.collectAsState()
    val listState = rememberLazyListState()

    // 쓰는 중인 답을 따라 내려간다. 사용자가 위로 올려 읽고 있으면 그대로 둔다.
    var follow by remember { mutableStateOf(true) }
    var streamed by remember { mutableStateOf(false) }
    LaunchedEffect(messages.size, busy) {
        if (messages.lastOrNull()?.fromUser != false && busy) { follow = true; streamed = false }
        val last = messages.size + (if (busy) 1 else 0) - 1
        // 써지는 걸 따라 읽은 답은 다 됐다고 첫머리로 되돌리지 않는다.
        if (last >= 0 && !streamed) listState.animateScrollToItem(last)
    }
    LaunchedEffect(listState.isScrollInProgress) {
        if (!listState.isScrollInProgress) follow = !listState.canScrollForward
    }
    LaunchedEffect(controller) {
        controller.draft.collect { text ->
            if (text == null) return@collect
            streamed = true
            if (follow && !listState.isScrollInProgress) listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0), Int.MAX_VALUE / 2)
        }
    }

    Column(modifier) {
        if (axiom != null) SuggestionCard(axiom, controller.memory, onOpenRoutine)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty() && !busy) {
                Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("무엇을 도와드릴까요?", style = MaterialTheme.typography.displaySmall)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item { Spacer(Modifier.size(4.dp)) }
                items(messages) { m ->
                    Message(m) {
                        val turn = m.turn
                        if (turn != null && !locked) WrongButton(mistakes.items.any { it.id == turn.id }) { controller.mistakes.toggle(turn) }
                    }
                }
                if (busy) item {
                    val draft by controller.draft.collectAsState()
                    draft?.let { Draft(it) } ?: Thinking()
                }
            }
        }
        Composer(
            input = input,
            onInput = { input = it },
            mic = mic,
            busy = busy,
            onMic = onMic,
            onSend = { controller.send(input); input = "" },
            onStop = controller::stop,
        )
    }
}

@Composable
private fun Message(m: UiMessage, actions: @Composable () -> Unit) {
    val shown = if (!m.fromUser && m.isError) "⚠ ${m.text}" else m.text
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (m.fromUser) Alignment.End else Alignment.Start,
    ) {
        SelectionContainer {
            if (m.fromUser) {
                Text(
                    shown,
                    color = EveColors.OnUserBubble,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .background(EveColors.UserBubble, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp))
                        .padding(horizontal = 18.dp, vertical = 11.dp),
                )
            } else {
                Text(
                    shown,
                    color = if (m.isError) EveColors.Error else EveColors.Text,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(end = 24.dp),
                )
            }
        }
        m.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText) }
        Row {
            CopyButton(m.text)
            actions()
        }
    }
}

/** 쓰는 중인 답. 다 쓰면 [Message]로 바뀐다. */
@Composable
private fun Draft(text: String) = Text(
    text,
    color = EveColors.Text,
    style = MaterialTheme.typography.bodyLarge,
    modifier = Modifier.fillMaxWidth().padding(end = 24.dp),
)

@Composable
private fun CopyButton(text: String) {
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    IconButton(
        onClick = {
            clipboard.setText(AnnotatedString(text))
            // Android 13+는 시스템이 복사 알림을 직접 띄운다.
            if (android.os.Build.VERSION.SDK_INT < 33) {
                android.widget.Toast.makeText(ctx, "복사했어요", android.widget.Toast.LENGTH_SHORT).show()
            }
        },
        modifier = Modifier.size(32.dp),
    ) {
        Icon(EveIcons.Copy, contentDescription = "복사", tint = EveColors.SubText, modifier = Modifier.size(16.dp))
    }
}

/** 틀린 답 모음에 담기. 담겨 있으면 진하게 보이고, 다시 누르면 뺀다. */
@Composable
private fun WrongButton(saved: Boolean, onToggle: () -> Unit) {
    val ctx = LocalContext.current
    IconButton(
        onClick = {
            onToggle()
            android.widget.Toast.makeText(ctx, if (saved) "모음에서 뺐어요" else "틀린 답으로 담았어요", android.widget.Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier.size(32.dp),
    ) {
        Icon(
            EveIcons.ThumbDown, contentDescription = if (saved) "틀린 답 취소" else "틀렸어요",
            tint = if (saved) EveColors.Error else EveColors.SubText, modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun Thinking() {
    val t = rememberInfiniteTransition(label = "thinking")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        repeat(3) { i ->
            val a by t.animateFloat(
                0.25f, 1f,
                infiniteRepeatable(tween(600, delayMillis = i * 150), RepeatMode.Reverse),
                label = "dot$i",
            )
            Box(Modifier.size(7.dp).alpha(a).background(EveColors.Text, CircleShape))
        }
    }
}

@Composable
private fun Composer(
    input: String,
    onInput: (String) -> Unit,
    mic: MicState,
    busy: Boolean,
    onMic: (() -> Unit)?,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    // 인식기가 실제로 듣기 시작해야 색이 켜진다. 준비 중에 한 말은 잘리므로 구분해서 보여준다.
    val listening = mic == MicState.LISTENING
    val micOn = mic != MicState.OFF
    Surface(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(26.dp),
        color = EveColors.Card,
        border = BorderStroke(1.dp, if (listening) EveColors.Accent else EveColors.Line),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 24.dp)) {
                if (input.isEmpty()) {
                    Text(when (mic) {
                        MicState.LISTENING -> "듣는 중… 말하세요"
                        MicState.PREPARING -> "마이크 준비 중…"
                        MicState.OFF -> "빌레에게 말하기…"
                    }, color = EveColors.SubText, style = MaterialTheme.typography.bodyLarge)
                }
                BasicTextField(
                    value = input,
                    onValueChange = onInput,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = EveColors.Text),
                    cursorBrush = SolidColor(EveColors.Text),
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (onMic != null) {
                    IconButton(
                        onClick = onMic,
                        enabled = !busy,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (listening) EveColors.Accent else Color.Transparent,
                            contentColor = if (listening) EveColors.Bg else EveColors.Text,
                            disabledContentColor = EveColors.SubText,
                        ),
                    ) { Icon(if (micOn) EveIcons.Stop else EveIcons.Mic, contentDescription = if (micOn) "듣기 중지" else "말하기") }
                }
                // 답하는 동안에는 같은 자리에서 멈출 수 있다.
                IconButton(
                    onClick = if (busy) onStop else onSend,
                    enabled = busy || input.isNotBlank(),
                    modifier = Modifier.padding(start = 4.dp).size(40.dp),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (busy) EveColors.Text else EveColors.Accent,
                        contentColor = EveColors.Bg,
                        disabledContainerColor = EveColors.Muted,
                        disabledContentColor = EveColors.SubText,
                    ),
                ) {
                    Icon(
                        if (busy) EveIcons.Stop else EveIcons.ArrowUp,
                        contentDescription = if (busy) "답변 중지" else "보내기", modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** 엑시옴 제안 하나를 대화 위에 보여 준다. 승인해야 반영되고, 무시하면 30일간 다시 안 뜬다. 잠금 중엔 숨김. */
@Composable
private fun SuggestionCard(
    axiom: dev.eve.assistant.axiom.AxiomRepository,
    memory: dev.eve.assistant.data.MemoryStore,
    onOpenRoutine: () -> Unit,
) {
    val book by axiom.suggestions.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val locked by rememberLocked(ctx)
    val s = book.active.firstOrNull() ?: return
    if (locked) return
    androidx.compose.material3.Surface(
        color = EveColors.Card,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(s.title, style = MaterialTheme.typography.titleSmall)
            if (s.reason.isNotBlank()) Text(s.reason, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            androidx.compose.foundation.layout.Row {
                androidx.compose.material3.TextButton(onClick = {
                    when (val body = axiom.accept(s.id)?.body) {
                        is eve.core.axiom.SuggestionBody.NewRoutine -> {
                            body.packageName?.let(axiom::clearAppFailures)
                            startSuggestedRoutine(ctx, body.name, body.triggers, body.packageName)
                            onOpenRoutine()
                        }
                        is eve.core.axiom.SuggestionBody.LearnedRoutine -> {
                            (ctx.applicationContext as dev.eve.assistant.EveApp).routines.save(body.toRoutine())
                            if (body.replaceId != null) axiom.clearRoutineFailures(body.name)
                            android.widget.Toast.makeText(ctx, "'${body.name}' 루틴을 저장했어요", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        is eve.core.axiom.SuggestionBody.FixRoutine -> {
                            val r = (ctx.applicationContext as dev.eve.assistant.EveApp).routines.routines.value
                                .firstOrNull { it.id == body.routineId }
                            if (r != null) {
                                axiom.clearRoutineFailures(r.name)
                                RoutineDraft.draft = r
                                onOpenRoutine()
                            }
                        }
                        is eve.core.axiom.SuggestionBody.MemoryMerge -> memory.applyMerge(body)
                        null -> Unit
                    }
                }) {
                    Text(when (s.body) {
                        is eve.core.axiom.SuggestionBody.NewRoutine -> "만들기"
                        is eve.core.axiom.SuggestionBody.LearnedRoutine -> "저장"
                        is eve.core.axiom.SuggestionBody.FixRoutine -> "다시 녹화"
                        is eve.core.axiom.SuggestionBody.MemoryMerge -> "정리하기"
                    })
                }
                androidx.compose.material3.TextButton(onClick = { axiom.dismiss(s.id) }) { Text("무시") }
            }
        }
    }
}

/** 잠금 상태를 화면 켜짐/꺼짐/잠금 해제 때마다 다시 읽는다. */
@Composable
private fun rememberLocked(ctx: android.content.Context): androidx.compose.runtime.State<Boolean> {
    fun now() = ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked ?: true
    val state = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(now()) }
    androidx.compose.runtime.DisposableEffect(ctx) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) { state.value = now() }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_USER_PRESENT)
        }
        // 시스템 방송만 받으므로 내보내기 플래그가 필요 없다.
        ctx.registerReceiver(receiver, filter)
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }
    return state
}
