package eve.core

/**
 * 원래 모델이 과부하(502/503/504/529)면 예비 모델로 다시 보낸다.
 * 한 번 넘어가면 이 인스턴스(=요청 하나) 동안은 예비 모델을 계속 쓴다.
 * 인스턴스는 요청마다 새로 만들므로, 다음 요청은 다시 원래 모델부터 시작한다.
 */
class FallbackChatClient(
    private val primary: ChatClient,
    private val fallback: ChatClient?,
) : ChatClient {
    companion object {
        val OVERLOAD_CODES = setOf(502, 503, 504, 529)
    }

    @Volatile var usingFallback = false
        private set

    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
        if (usingFallback && fallback != null) return fallback.complete(messages, tools)
        return try {
            primary.complete(messages, tools)
        } catch (e: ChatApiException) {
            if (fallback == null || e.code !in OVERLOAD_CODES) throw e
            usingFallback = true
            fallback.complete(messages, tools)
        }
    }
}

/** 설정값으로 요청 하나용 클라이언트를 만든다. 예비 모델이 비었거나 같으면 원래 모델만. */
fun chatClientFor(baseUrl: String, apiKey: String, model: String, fallbackModel: String): ChatClient {
    val primary = OpenAiChatClient(baseUrl, apiKey, model)
    val fb = fallbackModel.trim().takeIf { it.isNotEmpty() && it != model.trim() }
        ?.let { OpenAiChatClient(baseUrl, apiKey, it) }
    return if (fb == null) primary else FallbackChatClient(primary, fb)
}
