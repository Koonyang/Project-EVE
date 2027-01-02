package dev.eve.assistant.ui

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.exec.AndroidActionExecutor
import dev.eve.assistant.exec.ScreenHooks
import eve.core.ConfirmGate
import eve.core.Agent
import eve.core.ChatApiException
import eve.core.ChatMessage
import eve.core.memory.toPrompt
import eve.core.OpenAiChatClient
import eve.core.SecurityContext
import eve.core.Unlocker
import eve.core.matchesStyle
import eve.core.effectiveSecurity
import android.app.KeyguardManager
import dev.eve.assistant.routine.RoutineRepository
import dev.eve.assistant.voice.Speaker
import eve.core.Action
import eve.core.feedback.Mistake
import eve.core.feedback.Mistakes
import eve.core.routine.matchRoutine
import eve.core.routine.routineSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiMessage(
    val fromUser: Boolean, val text: String, val isError: Boolean = false, val note: String? = null,
    /** 이 답이 나온 차례의 기록. 틀렸다고 누르면 [dev.eve.assistant.data.MistakeStore]에 저장한다. */
    val turn: Mistake? = null,
)

private const val STOPPED = "멈췄어요."
private val QUICK_STOPPED = mapOf(eve.core.CANCELLED to "취소했어요.", eve.core.NEED_UNLOCK to "잠금을 풀어야 할 수 있어요.")

/** 앱 화면과 어시스턴트 세션이 함께 쓰는 대화 상태. 대화 원문은 메모리에만 두고, 끝나면 요약만 남긴다([talks]). */
class ChatController(
    context: Context,
    val settings: SecureSettings,
    val gate: ConfirmGate,
    private val routines: RoutineRepository,
    private val scope: CoroutineScope,
    val memory: dev.eve.assistant.data.MemoryStore = dev.eve.assistant.data.MemoryStore(context),
    private val axiom: dev.eve.assistant.axiom.AxiomRepository? = null,
    val mistakes: dev.eve.assistant.data.MistakeStore = dev.eve.assistant.data.MistakeStore(context, settings),
) {
    private val appContext = context.applicationContext
    private val _messages = MutableStateFlow<List<UiMessage>>(emptyList())
    val messages: StateFlow<List<UiMessage>> = _messages.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _launched = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** 다른 앱 화면을 띄웠을 때 발생. 어시스턴트 세션은 이걸 받고 닫힌다. */
    val launched: SharedFlow<Unit> = _launched.asSharedFlow()
    private val _background = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** 빌레 앱 화면을 뒤로 보내야 할 때 발생(앱 안 대화에서 지금 화면을 조작할 때). */
    val background: SharedFlow<Unit> = _background.asSharedFlow()

    private val _draft = MutableStateFlow<String?>(null)
    /** AI가 쓰는 중인 답. 아직 없으면 null. 다 쓰면 [messages]로 옮겨진다. */
    val draft: StateFlow<String?> = _draft.asStateFlow()
    /** 늦게 도착한 옛 요청의 조각을 거르는 번호. */
    private var draftTurn = 0

    /** 답을 쓰는 동안 지금까지 쓴 글로 호출(메인 스레드). null이면 지금까지 쓴 건 답이 아니다. */
    var onDraft: ((String?) -> Unit)? = null

    /** 응답이 나오면 호출 (음성 출력용). */
    var onReply: ((String) -> Unit)? = null

    /** 이번 호출의 보안 상태. 핸즈프리 화면이 설정하고, 사용자 문장마다 말투 판정을 갱신한다. */
    @Volatile var security: SecurityContext = SecurityContext()

    /** 핸즈프리(이름 호출) 대화 화면이 떠 있는 동안 true. 이때만 목소리 인증 결과를 믿는다. */
    @Volatile var handsFreeActive: Boolean = false

    /** 잠금 해제를 요청할 수 있는 화면이 있을 때 설정. */
    @Volatile var unlocker: Unlocker? = null

    private val history = mutableListOf<ChatMessage>()
    /** 새 대화를 시작할 때마다 는다. */
    private var talkId = 0

    /** 지난 대화 요약. */
    val talks = eve.core.memory.TalkKeeper(
        dev.eve.assistant.data.TalkFile(appContext, settings), scope,
        enabled = { settings.talkMemoryEnabled },
        client = {
            if (settings.isConfigured) settings.lightClient() else null
        },
    )
    /** 결과를 그 자리에서 그려 보여 주는 화면(홈 위젯에서 늘어난 바). 메인 스레드에서 불린다. */
    interface Stage {
        /** 새로 시킨 말이 있어 앞의 것을 치운다. */
        fun clear()
        fun card(card: eve.core.card.BarCard)
        /** 바코드를 여기에 띄웠으면 true. 아니면 바코드 화면을 연다. */
        fun barcode(perk: eve.core.perk.Perk): Boolean
    }

    @Volatile var stage: Stage? = null

    private val executor = AndroidActionExecutor(
        appContext, settings, gate, memory, talks,
        securityProvider = {
            val locked = appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
            effectiveSecurity(security, locked, handsFreeActive)
        },
        screenHooks = ScreenHooks(
            unlocker = { unlocker },
            onLaunched = { _launched.tryEmit(Unit) },
            routines = { routines.routines.value },
            onResult = { routineSpeaker.speak(it) },
            onNeedBackground = { _background.tryEmit(Unit) },
            client = {
                if (settings.isConfigured) newChatClient() else null
            },
            onLearned = { goal, pkg, steps ->
                eve.core.screen.LearnedRoutines.suggest(
                    lastUserText, goal, pkg, steps, routines.routines.value, System.currentTimeMillis(),
                )?.let { axiom?.offer(it) }
            },
            onRepaired = { r, index, steps ->
                axiom?.clearRoutineFailures(r.name) // 고친 경로 제안이 '다시 녹화' 제안보다 낫다
                eve.core.screen.LearnedRoutines.repair(r, index, steps, System.currentTimeMillis())?.let { axiom?.offer(it) }
            },
            onFailure = { e -> axiom?.recordFailure(e, routines.routines.value) },
        ),
        barcodeInPlace = { p -> withContext(Dispatchers.Main) { stage?.barcode(p) ?: false } },
    )

    /** 결과를 그려 보일 화면이 있으면 카드로도 보여 준다. 카드를 못 만들어도 일은 그대로 끝난다. */
    private val staged = eve.core.ActionExecutor { action ->
        executor.execute(action).also { out ->
            if (action is eve.core.Action.SearchInApp && "검색 결과를 엶" in out && settings.talkMemoryEnabled && canSeeMemories()) vocabulary?.learn(action.query, lastHeard)
            if (stage == null) return@also
            val life = (appContext as? dev.eve.assistant.EveApp)?.lifeLog
            val card = runCatching { eve.core.card.BarCards.of(action, out, { life?.book?.value }, java.time.LocalDate.now()) }.getOrNull()
            if (card != null) withContext(Dispatchers.Main) { stage?.card(card) }
        }
    }

    /** 마지막으로 AI에 넘긴 사용자 말. 화면 조작 성공 경로를 루틴으로 제안할 때 부르는 말로 쓴다. */
    @Volatile private var lastUserText = ""
    /** 그 말이 음성이었으면 들은 그대로. 타자면 null. */
    @Volatile private var lastHeard: eve.core.voice.Heard? = null
    private val vocabulary get() = (appContext as? dev.eve.assistant.EveApp)?.vocabulary

    /** 사용 기록(설정에서 켰고 엑시옴을 쓸 때만)을 남기는 실행기. 대화와 루틴 직접 실행 모두 이걸 쓴다. */
    private val loggedExecutor = eve.core.axiom.LoggingExecutor(
        staged,
        enabled = { axiom != null && settings.usageLogEnabled && settings.axiomConfigured },
        sink = { e -> axiom?.appendUsage(e) },
    )

    /** 진행 중인 AI 화면 조작을 멈춘다(대화창을 다시 열었을 때). */
    fun stopScreen(fromReturn: Boolean = false) = executor.stopScreen(fromReturn)
    /** 루틴 재생 결과용. 대화창은 이미 닫혀 onReply가 없으므로 앱 수준에서 읽는다(설정의 읽기 옵션 따름). */
    private val routineSpeaker by lazy { Speaker(appContext, settings) }
    private var job: Job? = null
    /** 지금 요청을 사용자가 중지 버튼으로 멈췄는지. */
    private var stopped = false

    /** 요청마다 새로 만든다. 과부하나 한도 초과로 예비 모델에 넘어가면 한동안(FallbackHold) 예비 모델을 바로 쓴다. */
    private fun newChatClient(effort: eve.core.ThinkingEffort = eve.core.ThinkingEffort.AUTO) =
        settings.chatClient(effort)

    /** 말을 듣기 시작할 때 부른다. 듣는 동안 AI 서버에 연결해 둔다. */
    fun warmUp() {
        vocabulary?.refresh()
        if (settings.isConfigured) eve.core.warmUpConnection(settings.baseUrl)
    }

    /** 음성으로 받은 말. 다른 후보까지 AI에 알려 잘못 들린 말을 바로잡게 한다. */
    fun send(heard: eve.core.voice.Heard) = send(heard.text, heard)

    fun send(text: String, heard: eve.core.voice.Heard? = null) {
        val t = text.trim()
        if (t.isEmpty() || _busy.value) return
        _messages.update { it + UiMessage(true, t) }
        stage?.clear()
        security = security.copy(styleOk = matchesStyle(t, settings.styleEndings))
        talks.heard(trusted = canSeeMemories())
        // 고치는 말이면 직전 답이 틀렸다는 뜻이다.
        if (eve.core.memory.Corrections.noteFor(history, t) != null && canSeeMemories()) {
            _messages.value.lastOrNull { !it.fromUser && !it.isError }?.turn?.let { mistakes.addAuto(it, t) }
        }
        matchRoutine(t, routines.routines.value)?.let { r ->
            runDirect(t, r.name)
            return
        }
        eve.core.calc.matchCalc(t)?.let { reply ->
            history += ChatMessage("user", t)
            history += ChatMessage("assistant", reply)
            add(reply, turn = lastTurn())
            onReply?.invoke(reply)
            return
        }
        eve.core.QuickCommand.of(eve.core.stripWakeName(t, settings.assistantName), java.time.ZonedDateTime.now())?.let { call ->
            runQuick(t, heard, call)
            return
        }
        askAi(t, heard)
    }

    private fun askAi(t: String, heard: eve.core.voice.Heard?) {
        if (!settings.isConfigured) {
            add("설정 화면에서 서버 주소, 모델, API 키를 먼저 입력해 주세요.", error = true)
            return
        }
        _busy.value = true
        stopped = false
        lastUserText = t
        lastHeard = heard
        val sentAt = System.currentTimeMillis()
        val turn = ++draftTurn
        job = scope.launch {
            eve.core.ChatLog.sink("전송→처리 시작 ${System.currentTimeMillis() - sentAt}ms")
            val before = history.toList()
            val talk = talkId
            val fixNote = eve.core.memory.Corrections.noteFor(history, t)
            try {
                val client = newChatClient(settings.thinkingEffort)
                val agent = Agent(client, loggedExecutor,
                    name = settings.assistantName, routines = routineSummary(routines.routines.value),
                    screenAgent = settings.screenAgentEnabled &&
                        dev.eve.assistant.access.EveAccessibilityService.isEnabled(appContext),
                    memoryBlock = memoryBlock(t),
                    heardNote = heard?.let { vocabulary?.note(it, private = canSeeMemories()) ?: it.note() }.orEmpty(),
                    strongClient = eve.core.strongClientFor(settings.baseUrl, settings.apiKey,
                        settings.model, settings.strongModel, settings.thinkingEffort),
                    strongName = settings.strongModel,
                    strongHold = eve.core.FallbackHold.forModel(settings.strongModel),
                    onDraft = { showDraft(turn, it) })
                eve.core.ChatLog.sink("AI 호출 전 준비 ${System.currentTimeMillis() - sentAt}ms")
                val out = agent.run(history, t).ifBlank { "완료했어요." }
                // 아주 빨리 끝난 답은 줄 서 있는 조각보다 먼저 여기 올 수 있다. 조각을 다 보여 준 뒤 마무리한다.
                kotlinx.coroutines.yield()
                eve.core.ChatLog.sink("답 완성 총 ${System.currentTimeMillis() - sentAt}ms")
                // AI가 교정을 기억하지 않았으면 직접 남긴다(잠금 중 타인 목소리면 저장 안 함).
                if (fixNote != null && canSeeMemories() &&
                    !eve.core.memory.Corrections.savedIn(history.drop(history.indexOfLast { it.role == "user" }.coerceAtLeast(0)))
                ) memory.add(fixNote, eve.core.memory.MemoryTopic.CORRECTIONS)
                talks.answered(history)
                draftTurn++
                _draft.value = null
                val note = listOfNotNull(agent.strongNote(), client.fallbackNote()).joinToString("\n").ifEmpty { null }
                add(out, note = note, turn = lastTurn(settings.model, note))
                onReply?.invoke(out)
            } catch (e: CancellationException) {
                dropDraft(turn)
                val kept = settle(talk, before)
                if (talk == talkId && stopped) add(kept?.notice(STOPPED) ?: STOPPED)
                throw e
            } catch (e: ChatApiException) {
                dropDraft(turn)
                addFailure(e.userMessage, settle(talk, before))
            } catch (e: Exception) {
                dropDraft(turn)
                addFailure("알 수 없는 오류: ${e.javaClass.simpleName}", settle(talk, before))
            } finally {
                _busy.value = false
            }
        }
    }

    /** 네트워크 스레드에서도 불린다. 메인에서 부르면 바로 처리해 순서를 지킨다. */
    private fun showDraft(turn: Int, text: String?) {
        // 바로 실행(immediate)하면 먼저 온 조각을 앞지를 수 있어 늘 줄을 세운다.
        scope.launch {
            if (turn != draftTurn) return@launch
            _draft.value = text?.takeIf { it.isNotBlank() }
            onDraft?.invoke(text)
        }
    }

    /** 답이 끝까지 못 나왔다. 새 요청이 이미 시작됐으면 그쪽 것은 건드리지 않는다. */
    private fun dropDraft(turn: Int) {
        if (turn != draftTurn) return
        draftTurn++
        _draft.value = null
        onDraft?.invoke(null)
    }

    private fun memoryBlock(t: String): String = if (canSeeMemories()) listOf(
        eve.core.memory.selectMemories(
            memory.book.value, t,
            history.takeLast(4).filter { it.role != "system" }.mapNotNull { it.content },
        ).toPrompt(),
        talks.promptBlock(),
    ).filter { it.isNotEmpty() }.joinToString("\n\n") else ""

    /** 뻔한 명령은 AI 없이 한다. 기록은 도구를 부른 것과 똑같이 남긴다. 해내지 못했으면 AI가 처음부터 맡는다. */
    private fun runQuick(t: String, heard: eve.core.voice.Heard?, call: eve.core.FunctionCall) {
        _busy.value = true
        stopped = false
        job = scope.launch {
            var handOver = false
            try {
                val action = eve.core.ToolParser.parse(call.name, call.arguments).getOrThrow()
                val known = action !is Action.OpenApp || withContext(Dispatchers.IO) {
                    eve.core.exactApp(action.name, dev.eve.assistant.exec.Launcher(appContext) {}.apps()) != null
                }
                if (!known) { handOver = true; return@launch }
                val result = loggedExecutor.execute(action)
                val stop = result == eve.core.CANCELLED || result == eve.core.NEED_UNLOCK
                val reply = if (stop) QUICK_STOPPED.getValue(result)
                    else eve.core.QuickReply.of(t, listOf(action to result), java.time.ZonedDateTime.now(), casual = eve.core.casualIn(memoryBlock(t)))
                        // 이미 했는데 AI에 넘기면 두 번 한다.
                        ?: result.takeIf { eve.core.ClaimCheck.acted(call.name, it) }
                if (reply == null) { handOver = true; return@launch }
                eve.core.ChatLog.sink("AI 없이 처리: ${call.name}")
                val id = "quick_${history.size}"
                history += ChatMessage("user", t)
                history += ChatMessage("assistant", "", listOf(eve.core.ToolCall(id, function = call)))
                history += ChatMessage("tool", result, toolCallId = id)
                history += ChatMessage("assistant", reply)
                add(reply, turn = lastTurn())
                onReply?.invoke(reply)
            } catch (e: CancellationException) {
                if (stopped) add(STOPPED)
                throw e
            } catch (e: Exception) {
                handOver = true
            } finally {
                _busy.value = false
                if (handOver) askAi(t, heard)
            }
        }
    }

    /** 정한 시각 카드에서 '지금 해'를 눌렀을 때. 다른 일을 하는 중이면 하지 않고 false. */
    fun runRoutine(name: String): Boolean {
        if (_busy.value) return false
        runDirect("$name 해 줘", name)
        return true
    }

    /** 부르는 말이 걸린 루틴은 AI 없이 바로 실행(무료 모델 한도 절약). */
    private fun runDirect(text: String, name: String) {
        _busy.value = true
        stopped = false
        job = scope.launch {
            try {
                val out = loggedExecutor.execute(Action.RunRoutine(name))
                history += ChatMessage("user", text)
                history += ChatMessage("assistant", out)
                add(out, turn = lastTurn())
                onReply?.invoke(out)
            } catch (e: CancellationException) {
                if (stopped) add(STOPPED)
                throw e
            } catch (e: Exception) {
                add("루틴 실행 오류: ${e.javaClass.simpleName}", error = true)
            } finally {
                _busy.value = false
            }
        }
    }

    /** 목록에서 고른 바코드 띄우기. 번호가 바뀌는 것은 앱이나 루틴으로 연다. */
    fun showBarcode(name: String) {
        scope.launch {
            val out = runCatching { loggedExecutor.execute(Action.ShowBarcode(name)) }.getOrElse { "바코드를 열지 못했어요." }
            android.widget.Toast.makeText(appContext, if (out.startsWith("오류")) "여는 앱이나 바코드 루틴이 필요해요." else out, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** 읽지도 듣지도 않는 중인지. 목소리를 맡은 화면이 넣는다. */
    var voiceIdle: (() -> Boolean)? = null

    /**
     * 뒤에서 하던 일의 결과를 들려준다. 끼어들게 되면(답하는 중, 이름 호출 대화, 녹음 중) 하지 않는다.
     * 잠겼거나 보는 화면이 없을 때도 하지 않는다. 들려줬으면 true. 메인 스레드에서 부른다.
     */
    fun announce(text: String): Boolean {
        val say = onReply ?: return false
        if (_busy.value || handsFreeActive || !gate.uiVisible || voiceIdle?.invoke() == false) return false
        if (appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) return false
        if (appContext.getSystemService(android.media.AudioManager::class.java)?.activeRecordingConfigurations?.isNotEmpty() == true) return false
        history += ChatMessage("assistant", text)
        add(text)
        say(text)
        return true
    }

    /** 대화 기록에 남기지 않는 안내/오류 메시지. */
    fun notice(text: String) = add(text, error = true)

    /** 사용자가 누른 중지. 이미 한 일은 기록에 남고 화면에 알린다. */
    fun stop() {
        if (!_busy.value) return
        stopped = true
        cancelCurrent()
    }

    /** 진행 중인 요청을 취소(핸즈프리 종료 시). */
    fun cancelCurrent() {
        job?.cancel()
        gate.answer(false)
    }

    fun reset() {
        stopped = false
        job?.cancel()
        gate.answer(false)
        talks.end()
        talkId++
        history.clear()
        _messages.value = emptyList()
    }

    /** 잠금 상태에서 본인 목소리가 아니면 개인 기억을 AI에 넘기지 않는다. */
    private fun canSeeMemories(): Boolean {
        val locked = appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
        val s = effectiveSecurity(security, locked, handsFreeActive)
        return !s.locked || s.voiceVerified
    }

    /** 답을 끝까지 못 받은 차례를 정리한다. 폰에 이미 한 일이 있으면 기록을 남기고 돌려주고, 없으면 그 차례를 지운다. */
    private fun settle(talk: Int, before: List<ChatMessage>): eve.core.Unfinished.Kept? {
        if (talk != talkId) return null // 이미 새 대화다
        val kept = eve.core.Unfinished.keep(history)
        val next = kept?.history ?: before
        history.clear()
        history += next
        if (kept != null) talks.answered(history)
        return kept
    }

    private fun addFailure(why: String, kept: eve.core.Unfinished.Kept?) = add(kept?.notice(why) ?: why, error = true)

    /** 방금 끝난 차례의 기록. [model]이 비면 AI를 안 쓴 답(계산·루틴). */
    private fun lastTurn(model: String = "", note: String? = null): Mistake? =
        Mistakes.capture(history, System.currentTimeMillis(), model, note, dev.eve.assistant.BuildConfig.VERSION_NAME)

    private fun add(text: String, error: Boolean = false, note: String? = null, turn: Mistake? = null) {
        _messages.update { it + UiMessage(false, text, error, note, turn) }
    }
}
