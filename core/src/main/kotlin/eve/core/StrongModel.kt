package eve.core

import eve.core.tools.toolSpec

const val THINK_HARDER = "think_harder"

/** 평소 모델이 어렵다고 판단하면 부르는 도구. 실행하지 않고, 같은 요청을 센 모델에 다시 보내는 신호로만 쓴다. */
val THINK_HARDER_SPEC: ToolSpec = toolSpec(
    THINK_HARDER,
    "어려운 질문을 더 똑똑한 모델에 넘긴다. 여러 조건을 따지는 비교·추천, 논리·수학 문제, 긴 계획, 코딩, " +
        "법·의료·돈 관련 판단처럼 깊이 따져야 하거나 네 답에 확신이 없을 때 쓴다. " +
        "답하거나 다른 도구를 부르기 전에 맨 먼저 이것만 부른다. " +
        "폰 조작, 일정, 단순 검색, 잡담, 짧은 사실 질문에는 쓰지 않는다",
)

private val ASKS_DEPTH = Regex(
    "(깊게|깊이|깊이 있게|곰곰이|신중하게|신중히|꼼꼼하게|꼼꼼히|제대로|잘|천천히|더)\\s*(좀\\s*)?(생각|고민|따져|분석)\\S*\\s*(봐|보고|줘|해|답|말|알려)",
)

/** 사용자가 깊이 생각해 달라고 직접 말했는지. 이때는 평소 모델을 거치지 않고 바로 센 모델에 보낸다. */
fun asksDeepThinking(text: String): Boolean = ASKS_DEPTH.containsMatchIn(text)

/**
 * 요청 하나 동안 평소 모델과 센 모델 중 누구에게 보낼지 정한다.
 * 센 모델이 실패하면(한도, 시간 초과 등) 평소 모델로 돌아가 끝까지 답한다.
 * 과부하나 한도로 실패했으면 [hold] 동안은 물어보지 않는다. 질문마다 막힌 서버를 기다리지 않게.
 */
class StrongRouter(
    private val normal: ChatClient,
    private val strong: ChatClient?,
    private val strongName: String = "",
    private val hold: FallbackHold = FallbackHold(),
) {
    private var active = false
    private var failure: ChatApiException? = null

    /** 지금 센 모델로 넘길 수 있는지. */
    val canEscalate: Boolean get() = strong != null && !active && failure == null && !hold.active()

    /** 센 모델에 묻고 싶었지만 막혀서 쉬는 중이라 못 물었는지. */
    private var skipped = false

    fun escalate() {
        if (canEscalate) active = true
        else if (strong != null && !active && failure == null) skipped = true
    }

    /** tools에는 [THINK_HARDER_SPEC]을 넣지 않는다. 넘길 수 있을 때만 여기서 붙인다. */
    suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit = {}): ChatMessage {
        if (active && strong != null) {
            try {
                return strong.complete(messages, tools, onText)
            } catch (e: ChatApiException) {
                ChatLog.sink("센 모델 $strongName 실패(${e.code}), 평소 모델로 답함")
                active = false
                failure = e
                if (e.code == FallbackChatClient.QUOTA_CODE) hold.tripQuota(e.retryAfterSec)
                else if (e.code in FallbackChatClient.OVERLOAD_CODES) hold.trip()
            }
        }
        return normal.complete(messages, if (canEscalate && tools.isNotEmpty()) tools + THINK_HARDER_SPEC else tools, onText)
    }

    /** 답 밑에 보여 줄 안내. 평소 모델만 썼으면 null. */
    fun note(): String? = when {
        active -> "센 모델($strongName)이 답했어요"
        failure != null -> "센 모델($strongName)이 " + when (failure?.code) {
            429 -> "한도에 걸려"
            404 -> "없는 이름이라"
            else -> "응답하지 않아"
        } + " 평소 모델이 답했어요"
        skipped -> "센 모델($strongName)이 조금 전에 ${if (hold.quota) "한도에 걸려" else "응답하지 않아"} 평소 모델이 답했어요"
        else -> null
    }
}

/** 설정값으로 센 모델용 클라이언트를 만든다. 비었거나 평소 모델과 같으면 null. */
fun strongClientFor(baseUrl: String, apiKey: String, model: String, strongModel: String, effort: ThinkingEffort): ChatClient? =
    strongModel.trim().takeIf { it.isNotEmpty() && it != model.trim() }
        ?.let { OpenAiChatClient(baseUrl, apiKey, it, effort = effort, hasBackup = true) }
