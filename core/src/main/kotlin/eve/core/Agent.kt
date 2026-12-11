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
            val reply = client.complete(history.toList(), ToolCatalog.specs)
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
