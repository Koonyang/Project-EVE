package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ChatModelsTest {
    @Test
    fun parsesToolCallResponse() {
        val json = """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"set_alarm","arguments":"{\"hour\":7,\"minute\":0}"}}]}}],"usage":{}}"""
        val res = EveJson.decodeFromString(ChatResponse.serializer(), json)
        val call = res.choices[0].message.toolCalls!![0]
        assertEquals("set_alarm", call.function.name)
        assertEquals("c1", call.id)
    }

    @Test
    fun encodesToolResultMessage() {
        val s = EveJson.encodeToString(ChatMessage.serializer(), ChatMessage(role = "tool", content = "ok", toolCallId = "c1"))
        assertTrue(s.contains("\"tool_call_id\":\"c1\""), s)
        assertFalse(s.contains("tool_calls"), s)
    }
}

class ChatModelsCompatTest {
    @Test fun toolCallWithoutIdParses() {
        val json = """{"choices":[{"message":{"role":"assistant","tool_calls":[{"type":"function","function":{"name":"set_timer","arguments":"{}"}}]}}]}"""
        val res = EveJson.decodeFromString(ChatResponse.serializer(), json)
        assertEquals("", res.choices[0].message.toolCalls!![0].id)
    }
}
