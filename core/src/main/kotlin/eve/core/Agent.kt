package eve.core

import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.coroutines.CancellationException

const val TOO_MANY_STEPS = "작업이 너무 길어져 중단했어요."

fun interface ActionExecutor {
    suspend fun execute(action: Action): String
}

class Agent(
    private val client: ChatClient,
    private val executor: ActionExecutor,
    private val maxSteps: Int = 5,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val locale: Locale = Locale.getDefault(),
    private val name: String = DEFAULT_NAME,
) {
    suspend fun run(history: MutableList<ChatMessage>, userText: String): String {
        val system = ChatMessage("system", systemPrompt(clock(), locale, name))
        if (history.firstOrNull()?.role == "system") history[0] = system else history.add(0, system)
        history += ChatMessage("user", userText)
        repeat(maxSteps) {
            val raw = client.complete(history.toList(), ToolCatalog.specs)
            val reply = normalizeReply(raw, history.size)
            history += reply
            val calls = reply.toolCalls.orEmpty()
            if (calls.isEmpty()) return reply.content.orEmpty()
            for (call in calls) {
                val result = ToolParser.parse(call.function.name, call.function.arguments).fold(
                    onSuccess = { action ->
                        try {
                            executor.execute(action)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            "오류: ${e.message}"
                        }
                    },
                    onFailure = { "오류: ${it.message}" },
                )
                history += ChatMessage("tool", result, toolCallId = call.id)
            }
        }
        return TOO_MANY_STEPS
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
