package eve.core

/** AI 호출 시간 로그를 받을 곳. 앱이 시작할 때 Logcat으로 연결한다. */
object ChatLog {
    @Volatile var sink: (String) -> Unit = {}
}

/**
 * 과부하가 나면 일정 시간(기본 5분) 동안 원래 모델을 건너뛰고 예비 모델로 바로 보낸다.
 * 과부하가 잦을 때 요청마다 원래 모델의 503을 기다리는 시간을 없애려고.
 * 앱 전체(대화·알림·화면·통화)가 하나를 같이 쓴다.
 */
class FallbackHold(
    private val holdMs: Long = DEFAULT_HOLD_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val DEFAULT_HOLD_MS = 5 * 60_000L
        val shared = FallbackHold()
    }

    @Volatile private var until = 0L

    fun active(): Boolean = clock() < until
    fun trip() { until = clock() + holdMs }
    fun reset() { until = 0L }
}

/**
 * 원래 모델이 과부하(502/503/504/529)면 예비 모델로 다시 보낸다.
 * 한 번 넘어가면 이 인스턴스(=요청 하나) 동안, 그리고 [hold]가 켜진 동안은 예비 모델을 계속 쓴다.
 * 모든 호출의 걸린 시간을 [log]로 남긴다.
 */
class FallbackChatClient(
    private val primary: ChatClient,
    private val fallback: ChatClient?,
    private val hold: FallbackHold = FallbackHold(),
    private val log: (String) -> Unit = {},
    private val primaryName: String = "primary",
    private val fallbackName: String = "fallback",
    private val clock: () -> Long = System::currentTimeMillis,
) : ChatClient {
    companion object {
        val OVERLOAD_CODES = setOf(502, 503, 504, 529)
    }

    @Volatile var usingFallback = false
        private set

    /** 예비 모델이 답했으면 화면에 보여 줄 안내, 아니면 null. */
    fun fallbackNote(): String? = if (usingFallback) "과부하로 예비 모델($fallbackName)이 답했어요" else null

    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
        if (fallback != null && (usingFallback || hold.active())) {
            usingFallback = true
            return timed(fallbackName, "예비 유지", fallback, messages, tools)
        }
        val start = clock()
        return try {
            primary.complete(messages, tools).also { log("$primaryName 성공 ${clock() - start}ms") }
        } catch (e: ChatApiException) {
            val ms = clock() - start
            if (fallback == null || e.code !in OVERLOAD_CODES) {
                log("$primaryName 실패(${e.code ?: e.cause?.javaClass?.simpleName}) ${ms}ms")
                throw e
            }
            log("$primaryName 과부하(${e.code}) ${ms}ms 대기 후 예비로 전환")
            usingFallback = true
            hold.trip()
            timed(fallbackName, "예비 전환", fallback, messages, tools)
        }
    }

    private suspend fun timed(name: String, why: String, c: ChatClient, messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
        val start = clock()
        return try {
            c.complete(messages, tools).also { log("$name 성공 ${clock() - start}ms ($why)") }
        } catch (e: ChatApiException) {
            log("$name 실패(${e.code ?: e.cause?.javaClass?.simpleName}) ${clock() - start}ms ($why)")
            throw e
        }
    }
}

/** 설정값으로 요청 하나용 클라이언트를 만든다. 예비 모델이 비었거나 같으면 예비 없이(시간 로그만). */
fun chatClientFor(
    baseUrl: String,
    apiKey: String,
    model: String,
    fallbackModel: String,
    hold: FallbackHold = FallbackHold.shared,
    log: (String) -> Unit = { ChatLog.sink(it) },
    effort: ThinkingEffort = ThinkingEffort.AUTO,
): FallbackChatClient {
    val primary = OpenAiChatClient(baseUrl, apiKey, model, effort = effort)
    val fbName = fallbackModel.trim().takeIf { it.isNotEmpty() && it != model.trim() }
    val fb = fbName?.let { OpenAiChatClient(baseUrl, apiKey, it, effort = effort) }
    return FallbackChatClient(primary, fb, hold, log, model.trim(), fbName ?: "-")
}
