package eve.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val EveJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

@Serializable
data class ChatMessage(
    val role: String,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    /** 함께 보낼 화면 이미지(JPEG base64). 요청할 때만 content 조각으로 바뀌고 저장·직렬화되지 않는다. */
    @kotlinx.serialization.Transient val imageJpegBase64: String? = null,
)

@Serializable
data class ToolCall(
    val id: String = "",
    val type: String = "function",
    val function: FunctionCall,
    /** Gemini의 thought_signature 등 제공자별 추가 정보. 받은 그대로 다음 요청에 돌려보낸다. */
    @SerialName("extra_content") val extraContent: JsonObject? = null,
)

@Serializable
data class FunctionCall(val name: String, val arguments: String)

@Serializable
data class ToolSpec(val type: String = "function", val function: FunctionSpec)

@Serializable
data class FunctionSpec(val name: String, val description: String, val parameters: JsonObject)

@Serializable
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val tools: List<ToolSpec>? = null,
    /** low|medium|high. null이면 보내지 않는다(모델 기본값). */
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    /** true면 답을 조각조각 받는다. null이면 보내지 않는다. */
    val stream: Boolean? = null,
)

@Serializable
data class ChatResponse(val choices: List<Choice>)

@Serializable
data class Choice(val message: ChatMessage)
