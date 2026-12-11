package eve.core

import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** Gemini(OpenAI 호환)는 도구 호출의 extra_content.google.thought_signature를 다음 요청에 그대로 돌려받아야 한다. */
class ThoughtSignatureTest {
    @Test fun extraContentRoundTrips() {
        val resp = """{"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"c1","type":"function",
            "function":{"name":"search_in_app","arguments":"{}"},
            "extra_content":{"google":{"thought_signature":"SIG123"}}}]}}]}"""
        val msg = EveJson.decodeFromString(ChatResponse.serializer(), resp).choices[0].message
        val req = EveJson.encodeToString(ChatRequest.serializer(), ChatRequest("m", listOf(msg)))
        assertTrue(req.contains("\"extra_content\":{\"google\":{\"thought_signature\":\"SIG123\"}}"), req)
    }

    @Test fun absentExtraContentNotSent() {
        val msg = ChatMessage("assistant", "", listOf(ToolCall("c1", function = FunctionCall("x", "{}"))))
        val req = EveJson.encodeToString(ChatRequest.serializer(), ChatRequest("m", listOf(msg)))
        assertTrue(!req.contains("extra_content"), req)
    }
}
