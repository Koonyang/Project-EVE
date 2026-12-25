package eve.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okio.BufferedSource

@Serializable
internal data class StreamChunk(val choices: List<StreamChoice> = emptyList(), val error: JsonElement? = null)

@Serializable
internal data class StreamChoice(val index: Int = 0, val delta: StreamDelta? = null)

@Serializable
internal data class StreamDelta(
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<StreamToolCall>? = null,
)

@Serializable
internal data class StreamToolCall(
    val index: Int? = null,
    val id: String? = null,
    val function: StreamFunction? = null,
    @SerialName("extra_content") val extraContent: JsonObject? = null,
)

@Serializable
internal data class StreamFunction(val name: String? = null, val arguments: String? = null)

/** 조각들을 이어 붙여 메시지 하나로 만든다. */
internal class StreamAssembler {
    private class Call(val index: Int?) {
        var id = ""
        var name = ""
        val args = StringBuilder()
        var extra: JsonObject? = null
    }

    private val text = StringBuilder()
    private val calls = mutableListOf<Call>()
    private var any = false

    /** 글이 늘었으면 지금까지의 글 전체, 아니면 null. */
    fun add(chunk: StreamChunk): String? {
        val delta = chunk.choices.firstOrNull { it.index == 0 }?.delta ?: return null
        any = true
        delta.toolCalls.orEmpty().forEach(::addCall)
        if (delta.content.isNullOrEmpty()) return null
        text.append(delta.content)
        return text.toString()
    }

    private fun addCall(d: StreamToolCall) {
        val name = d.function?.name.orEmpty()
        val open = if (d.index != null) calls.lastOrNull { it.index == d.index } else calls.lastOrNull()
        // 함께 부른 도구들의 번호를 모두 0으로 보내거나 아예 안 보내는 서버가 있다. id가 다르거나 이름이 또 오면 새 호출이다.
        val isNew = open == null ||
            (!d.id.isNullOrEmpty() && open.id.isNotEmpty() && d.id != open.id) ||
            (d.id.isNullOrEmpty() && name.isNotEmpty() && open.name.isNotEmpty())
        val call = if (isNew) Call(d.index).also { calls += it } else open!!
        if (!d.id.isNullOrEmpty()) call.id = d.id
        if (name.isNotEmpty()) call.name = name
        d.function?.arguments?.let { call.args.append(it) }
        d.extraContent?.let { call.extra = it }
    }

    fun message(): ChatMessage {
        if (!any) throw ChatApiException("AI 응답이 비어 있어요.")
        return ChatMessage(
            "assistant",
            text.toString().ifEmpty { null },
            calls.map { ToolCall(it.id, function = FunctionCall(it.name, it.args.toString()), extraContent = it.extra) }.ifEmpty { null },
        )
    }
}

/** Server-Sent Events 본문을 끝까지 읽어 메시지 하나로 만든다. */
internal fun readStream(source: BufferedSource, onText: (String) -> Unit): ChatMessage {
    val out = StreamAssembler()
    while (true) {
        val line = source.readUtf8Line() ?: break
        if (!line.startsWith("data:")) continue // 빈 줄, 연결 유지용 주석(:), event: 줄
        val data = line.removePrefix("data:").trim()
        if (data == "[DONE]") break
        if (data.isEmpty()) continue
        val chunk = try {
            EveJson.decodeFromString(StreamChunk.serializer(), data)
        } catch (e: IllegalArgumentException) { // SerializationException 포함
            throw ChatApiException("AI 응답을 해석할 수 없어요.", e)
        }
        if (chunk.error != null) {
            val code = ((chunk.error as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
            throw if (code != null) httpError(code, data, null)
            else ChatApiException("AI가 답하다가 오류가 났어요." + serverErrorMessage(data)?.let { "\n서버 메시지: $it" }.orEmpty())
        }
        out.add(chunk)?.let(onText)
    }
    return out.message()
}
