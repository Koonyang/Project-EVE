package eve.core

import eve.core.compare.CompareGuard
import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.coroutines.CancellationException

const val CORRECTION_HINT = "방금 사용자 말은 네 직전 답을 고치는 말이야. 고친 대로 처리하고, " +
    "무엇을 틀렸고 앞으로 어떻게 해야 하는지 한 문장으로 remember(topic=corrections) 해."

/** look_at_screen 결과는 그 답에만 쓰고 대화 기록에서는 이것으로 바꾼다. */
const val SCREEN_SCRUBBED = "[화면 내용 생략]"

/** 도구 호출 한도를 다 썼을 때, 도구 없이 마지막 답을 받으려고 붙이는 안내. */
const val WRAP_UP_HINT = "도구를 더 쓸 수 없어. 지금까지 도구 결과로 알아낸 것만으로 사용자에게 답해. " +
    "끝내지 못한 일이 있으면 무엇이 남았는지 솔직하게 말해."

const val TOO_MANY_STEPS = "작업이 너무 길어져 중단했어요."

/** 바로 답으로 쓰는 도구 중, 오류면 AI가 이어서 처리하는 것. */
private val EXPLAINED = setOf("show_barcode", "save_barcode", "run_routine", "compare_report")

/** 바로 답으로 쓰는 도구 중, 다른 일도 같이 시켰으면 AI가 이어서 처리하는 것. 화면 조작·통역은 "들어가서 누르고"가 그 도구 하나의 일이라 뺀다. */
private val CONTINUES = setOf("show_barcode", "save_barcode", "run_routine", "compare_report")

fun interface ActionExecutor {
    suspend fun execute(action: Action): String
}

/** 기억에 반말로 해 달라는 말이 있는지. */
fun casualIn(memoryBlock: String): Boolean = "반말" in memoryBlock && "존댓말" !in memoryBlock

class Agent(
    client: ChatClient,
    private val executor: ActionExecutor,
    private val maxSteps: Int = 10,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val locale: Locale = Locale.getDefault(),
    private val name: String = DEFAULT_NAME,
    private val routines: String = "",
    /** 실행하면 모델을 다시 부르지 않고 결과를 바로 답으로 쓰는 도구(무료 모델 한도 절약). */
    private val terminalTools: Set<String> = setOf("run_routine", "operate_screen", "interpret", "show_barcode", "save_barcode", "compare_report"),
    /** AI 화면 조작 사용 여부. 끄면 operate_screen 도구를 목록에서 뺀다. */
    private val screenAgent: Boolean = false,
    /** 이번 요청에 고른 기억 블록(selectMemories(...).toPrompt()). 시스템 프롬프트 끝에 넣는다. */
    private val memoryBlock: String = "",
    /** 이번 말이 음성 인식 결과일 때의 안내([eve.core.voice.Heard.note]). 타자로 친 말이면 빈 문자열. */
    private val heardNote: String = "",
    /** 보낼 대화 기록 최대 길이(system 제외). */
    private val maxHistory: Int = 40,
    /** 어려운 질문에만 쓸 센 모델. null이면 안 씀. */
    strongClient: ChatClient? = null,
    strongName: String = "",
    /** 센 모델이 막히면 한동안 안 묻게 하는 것. 요청마다 Agent를 새로 만드니 앱이 하나를 계속 넘긴다. */
    strongHold: FallbackHold = FallbackHold(),
    /**
     * 답을 쓰는 동안 지금까지 쓴 글 전체를 받는다([ChatClient.complete]의 onText). null이면 지금까지 쓴 건 답이 아니니
     * 버리라는 뜻(도구를 부르기 전에 한 말). 마지막 답은 [run]의 결과로도 돌려준다.
     */
    private val onDraft: (String?) -> Unit = {},
) {
    private val router = StrongRouter(client, strongClient, strongName, strongHold)

    /** 센 모델을 썼거나 쓰려다 실패했을 때의 안내([StrongRouter.note]). */
    fun strongNote(): String? = router.note()

    private val tools = ToolCatalog.specs.filter {
        // look_at_screen은 꺼져 있어도 남긴다. 빼면 AI가 까닭을 몰라 "화면을 볼 수 없어요"라고만 한다. 꺼졌는지는 실행할 때 알려 준다.
        screenAgent || it.function.name != "operate_screen"
    }

    suspend fun run(history: MutableList<ChatMessage>, userText: String): String {
        try {
            return runSteps(history, userText)
        } finally {
            scrubScreen(history)
        }
    }

    /** 이번 실행에서 읽은 화면 글자를 기록에서 지운다(다음 요청 때 다시 보내지 않게). */
    private fun scrubScreen(history: MutableList<ChatMessage>) {
        val ids = history.flatMap { m -> m.toolCalls.orEmpty() }
            .filter { it.function.name == "look_at_screen" }.map { it.id }.toSet()
        if (ids.isEmpty()) return
        for (i in history.indices) {
            val m = history[i]
            if (m.role == "tool" && m.toolCallId in ids && m.content != SCREEN_SCRUBBED) history[i] = m.copy(content = SCREEN_SCRUBBED)
        }
    }

    private suspend fun runSteps(history: MutableList<ChatMessage>, userText: String): String {
        val fix = eve.core.memory.Corrections.noteFor(history, userText) != null
        val system = ChatMessage("system", systemPrompt(clock(), locale, name, routines, screenAgent, memoryBlock) +
            (if (fix) "\n\n$CORRECTION_HINT" else "") +
            (if (heardNote.isNotEmpty()) "\n\n$heardNote" else ""))
        if (history.firstOrNull()?.role == "system") history[0] = system else history.add(0, system)
        history += ChatMessage("user", userText)
        trimHistory(history, maxHistory)
        if (asksDeepThinking(userText)) router.escalate()
        val casual = casualIn(memoryBlock)
        var acted = false
        val contacts = ContactGuard(userText)
        val guesses = GuessGuard(userText)
        val compares = CompareGuard(history)
        val more = QuickReply.wantsMore(userText)
        /** 도구 없이 했다고만 한 답. 이걸 짚어 한 번만 다시 시킨다. */
        var claim: ChatMessage? = null
        /** 폰 조작·저장 도구를 불렀지만 실패했는지. */
        var failed = false
        // 했다고 말만 한 답은 읽어 주기 전에 잡아야 해서, 확인이 끝날 때까지 보여 주지 않는다.
        val draft: (String?) -> Unit = { if (it == null || acted || !ClaimCheck.claims(userText, it)) onDraft(it) }
        repeat(maxSteps) { step ->
            ChatLog.sink("에이전트 ${step + 1}번째 호출")
            val messages = claim?.let { history + it + ChatMessage("user", if (failed) ClaimCheck.NUDGE_FAILED else ClaimCheck.NUDGE) } ?: history.toList()
            var raw = router.complete(messages, tools, draft)
            if (router.canEscalate && raw.toolCalls.orEmpty().any { it.function.name == THINK_HARDER }) {
                // 넘긴다는 답은 버리고(함께 부른 도구도 실행 안 함) 같은 요청을 센 모델에 다시 보낸다.
                ChatLog.sink("센 모델로 넘김")
                onDraft(null)
                router.escalate()
                raw = router.complete(messages, tools, draft)
            }
            var reply = normalizeReply(raw, history.size)
            val calls = reply.toolCalls.orEmpty()
            if (calls.isEmpty() && !acted) {
                val said = reply.content.orEmpty()
                if (claim == null && step < maxSteps - 1 && ClaimCheck.claims(userText, said)) {
                    ChatLog.sink("도구 없이 했다고 답함, 다시 시킴")
                    onDraft(null)
                    claim = reply
                    return@repeat
                }
                if (claim != null && ClaimCheck.stillClaims(userText, said)) reply = ChatMessage("assistant", ClaimCheck.NOT_DONE)
            }
            history += reply
            if (calls.isEmpty()) return reply.content.orEmpty()
            claim = null
            onDraft(null)
            ChatLog.sink("도구 호출: " + calls.joinToString { it.function.name })
            var terminal: String? = null
            val done = mutableListOf<Pair<Action, String>>()
            for (call in calls) {
                val parsed = ToolParser.parse(call.function.name, call.function.arguments)
                val result = parsed.fold(
                    onSuccess = { action ->
                        try {
                            contacts.block(action) ?: guesses.block(action) ?: compares.block(action) ?: contacts.check(action, executor.execute(action)).also { done += action to it }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            "오류: ${e.message}"
                        }
                    },
                    onFailure = { "오류: ${it.message}" },
                )
                parsed.onSuccess { guesses.check(it, result) }
                history += ChatMessage("tool", result, toolCallId = call.id)
                // 바코드나 루틴을 못 찾았으면 까닭을 보고 AI가 다시 고르거나 되묻는다.
                val tool = call.function.name
                if (tool in terminalTools && !(result.startsWith("오류") && tool in EXPLAINED) && !(more && tool in CONTINUES)) terminal = result
                if (ClaimCheck.acted(tool, result)) acted = true
                else if (tool !in ClaimCheck.LOOKUPS) failed = true
            }
            // 교정하는 말이면 무엇을 틀렸는지 AI가 기억까지 해야 하니 끝내지 않는다.
            if (terminal == null && !fix && done.size == calls.size) {
                terminal = QuickReply.of(userText, done, clock(), casual)?.also { ChatLog.sink("AI를 다시 부르지 않고 답함") }
            }
            if (terminal != null) {
                history += ChatMessage("assistant", terminal)
                return terminal
            }
        }
        val out = wrapUp(history)
        history += ChatMessage("assistant", out)
        return out
    }

    /** 한도까지 도구만 불렀을 때 알아낸 내용으로 답하게 한다. 이것도 안 되면 중단 안내. */
    private suspend fun wrapUp(history: List<ChatMessage>): String {
        ChatLog.sink("도구 한도 도달, 마무리 답 요청")
        val messages = history.mapIndexed { i, m ->
            if (i == 0) m.copy(content = m.content.orEmpty() + "\n\n$WRAP_UP_HINT") else m
        }
        return try {
            router.complete(messages, emptyList(), onDraft).content?.takeIf { it.isNotBlank() } ?: TOO_MANY_STEPS
        } catch (e: ChatApiException) {
            TOO_MANY_STEPS
        }
    }
}

/**
 * 서버 호환성: 도구 호출 메시지의 content가 null이면 ""로, 비어 있는 호출 id는 채운다.
 * (content null이나 빈 id를 거부하는 OpenAI 호환 서버가 있음)
 */
private fun normalizeReply(reply: ChatMessage, seq: Int): ChatMessage {
    val calls = reply.toolCalls?.takeIf { it.isNotEmpty() } ?: return reply
    return reply.copy(
        content = reply.content ?: "",
        toolCalls = calls.mapIndexed { i, c -> if (c.id.isBlank()) c.copy(id = "call_${seq}_$i") else c },
    )
}
