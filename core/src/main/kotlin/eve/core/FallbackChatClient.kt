package eve.core

/** AI 호출 시간 로그를 받을 곳. 앱이 시작할 때 Logcat으로 연결한다. */
object ChatLog {
    @Volatile var sink: (String) -> Unit = {}
}

/**
 * 과부하나 한도 초과가 나면 한동안 원래 모델을 건너뛰고 예비 모델로 바로 보낸다.
 * 요청마다 원래 모델의 실패를 기다리는 시간을 없애려고.
 * 앱 전체(대화·알림·화면·통화)가 하나를 같이 쓴다.
 */
class FallbackHold(
    private val holdMs: Long = DEFAULT_HOLD_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val DEFAULT_HOLD_MS = 5 * 60_000L
        /** 언제 풀리는지 모르는 한도 초과(하루 한도 등)일 때 쉬는 시간. */
        const val QUOTA_HOLD_MS = 60 * 60_000L
        val shared = FallbackHold()

        private val byModel = java.util.concurrent.ConcurrentHashMap<String, FallbackHold>()
        /** 센 모델과 뒤에서 쓰는 예비 모델용. 설정에서 다른 모델로 바꾸면 바로 써 보게 이름마다 따로 둔다. */
        fun forModel(model: String): FallbackHold = byModel.getOrPut(model) { FallbackHold() }
    }

    @Volatile private var until = 0L

    /** 쉬는 이유가 한도 초과인지(아니면 과부하). */
    @Volatile var quota = false
        private set

    fun active(): Boolean = clock() < until

    fun trip() { quota = false; until = clock() + holdMs }

    /** 한도 초과. 서버가 알려준 시간만큼, 모르면 1시간 쉰다. */
    fun tripQuota(retryAfterSec: Long?) {
        quota = true
        until = clock() + (retryAfterSec?.coerceIn(1, QUOTA_HOLD_MS / 1000)?.times(1000) ?: QUOTA_HOLD_MS)
    }

    fun reset() { until = 0L }
}

/**
 * 원래 모델이 과부하(502/503/504/529, 응답 없음도 504로 침)거나 한도를 넘으면(429) 예비 모델로 다시 보낸다.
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
        const val QUOTA_CODE = 429
        const val NO_FALLBACK_HINT = "설정 → AI 서비스에 예비 모델을 넣어 두면 이럴 때 대신 답해요."
    }

    @Volatile var usingFallback = false
        private set
    @Volatile private var quota = false

    /** 이 요청에서 원래 모델을 불러 봤는지. */
    @Volatile private var triedPrimary = false

    /** 예비 모델이 답했으면 화면에 보여 줄 안내, 아니면 null. */
    fun fallbackNote(): String? = when {
        !usingFallback -> null
        quota -> "한도를 다 써서 예비 모델($fallbackName)이 답했어요"
        else -> "과부하로 예비 모델($fallbackName)이 답했어요"
    }

    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage =
        route { it.complete(messages, tools) }

    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit): ChatMessage =
        route { it.complete(messages, tools, onText) }

    private suspend fun route(ask: suspend (ChatClient) -> ChatMessage): ChatMessage {
        if (fallback == null) return callPrimary(ask)
        if (usingFallback || hold.active()) {
            if (!usingFallback) quota = hold.quota
            usingFallback = true
            try {
                return timed(fallbackName, "예비 유지", fallback, ask)
            } catch (e: ChatApiException) {
                if (e.code != QUOTA_CODE) throw e
                if (triedPrimary) throw if (quota) bothUsedUp(e) else e
                // 예비도 한도에 걸렸다. 쉬게 해 둔 원래 모델이 그새 풀렸을 수 있다.
                return try {
                    callPrimary(ask).also { usingFallback = false; hold.reset() }
                } catch (p: ChatApiException) {
                    throw if (p.code == QUOTA_CODE) bothUsedUp(e) else p
                }
            }
        }
        try {
            return callPrimary(ask)
        } catch (e: ChatApiException) {
            quota = e.code == QUOTA_CODE
            if (!quota && e.code !in OVERLOAD_CODES) throw e
            usingFallback = true
            if (quota) hold.tripQuota(e.retryAfterSec) else hold.trip()
        }
        return try {
            timed(fallbackName, "예비 전환", fallback, ask)
        } catch (e: ChatApiException) {
            throw when {
                !quota -> e
                e.code == QUOTA_CODE -> bothUsedUp(e)
                else -> ChatApiException("평소 모델은 한도를 다 썼고, 예비 모델($fallbackName)도 답하지 못했어요.\n${e.userMessage}", e, e.code, e.retryAfterSec)
            }
        }
    }

    private fun bothUsedUp(e: ChatApiException) = ChatApiException(
        "평소 모델과 예비 모델($fallbackName) 둘 다 한도를 다 썼어요. 잠시 후 다시 시도하거나 설정에서 다른 모델로 바꿔 주세요.",
        e, QUOTA_CODE, e.retryAfterSec,
    )

    private suspend fun callPrimary(ask: suspend (ChatClient) -> ChatMessage): ChatMessage {
        val start = clock()
        triedPrimary = true
        return try {
            ask(primary).also { log("$primaryName 성공 ${clock() - start}ms") }
        } catch (e: ChatApiException) {
            val ms = clock() - start
            log(when {
                fallback != null && e.code in OVERLOAD_CODES -> "$primaryName 과부하(${e.code}) ${ms}ms 대기 후 예비로 전환"
                fallback != null && e.code == QUOTA_CODE -> "$primaryName 한도 초과(${e.retryAfterSec ?: "?"}초 뒤) ${ms}ms"
                else -> "$primaryName 실패(${e.code ?: e.cause?.javaClass?.simpleName}) ${ms}ms"
            })
            if (fallback == null && e.code == QUOTA_CODE)
                throw ChatApiException("${e.userMessage}\n$NO_FALLBACK_HINT", e, e.code, e.retryAfterSec)
            throw e
        }
    }

    private suspend fun timed(name: String, why: String, c: ChatClient, ask: suspend (ChatClient) -> ChatMessage): ChatMessage {
        val start = clock()
        return try {
            ask(c).also { log("$name 성공 ${clock() - start}ms ($why)") }
        } catch (e: ChatApiException) {
            log("$name 실패(${e.code ?: e.cause?.javaClass?.simpleName}) ${clock() - start}ms ($why)")
            throw e
        }
    }
}

/**
 * 뒤에서 하는 가벼운 일(대화 요약, 알림·화면·대화에서 일정 찾기)용. 예비 모델이 있으면 그걸 먼저 써서 평소 모델의 한도를 아낀다.
 * 예비 모델이 막히면 평소 모델이 대신한다. 예비 모델이 쉬는 것은 따로 세서 대화에 영향을 주지 않는다.
 */
fun lightClientFor(
    baseUrl: String,
    apiKey: String,
    model: String,
    fallbackModel: String,
    hold: FallbackHold = FallbackHold.forModel(fallbackModel.trim()),
): ChatClient =
    if (fallbackModel.isBlank()) chatClientFor(baseUrl, apiKey, model, "")
    else chatClientFor(baseUrl, apiKey, fallbackModel.trim(), model, hold)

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
    val fbName = fallbackModel.trim().takeIf { it.isNotEmpty() && it != model.trim() }
    val primary = OpenAiChatClient(baseUrl, apiKey, model, effort = effort, hasBackup = fbName != null)
    val fb = fbName?.let { OpenAiChatClient(baseUrl, apiKey, it, effort = effort) }
    return FallbackChatClient(primary, fb, hold, log, model.trim(), fbName ?: "-")
}
