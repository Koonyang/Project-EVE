package eve.core

import eve.core.memory.MemoryTopic
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MemoryTest {
    @Test fun parsesTools() {
        assertEquals(Action.Remember("고양이 이름은 보리"), ToolParser.parse("remember", """{"fact":"고양이 이름은 보리"}""").getOrThrow())
        assertEquals(Action.Forget("보리"), ToolParser.parse("forget", """{"fact":"보리"}""").getOrThrow())
    }

    @Test fun parsesRememberWithTopic() {
        assertEquals(Action.Remember("엄마 생일 5월", MemoryTopic.PEOPLE),
            ToolParser.parse("remember", """{"fact":"엄마 생일 5월","topic":"people"}""").getOrThrow())
        assertEquals(Action.Remember("x", null), ToolParser.parse("remember", """{"fact":"x","topic":"weird"}""").getOrThrow())
        assertEquals(Action.RecallMemory("엄마"), ToolParser.parse("recall_memory", """{"query":"엄마"}""").getOrThrow())
    }

    @Test fun promptIncludesMemoryBlockAndRules() {
        val now = ZonedDateTime.parse("2026-12-11T09:00+09:00[Asia/Seoul]")
        val p = systemPrompt(now, Locale.KOREA, memoryBlock = "사용자에 대해 기억하는 것:\n- 이름은 수현")
        assertTrue(p.contains("\n\n사용자에 대해 기억하는 것:\n- 이름은 수현\n\n현재 시각"))
        assertTrue(p.contains("corrections"))
        assertTrue(p.contains("recall_memory"))
        assertFalse(systemPrompt(now, Locale.KOREA).contains("기억하는 것:"))
    }

    @Test fun lockedRecallNeedsVoiceAndCalculateIsHarmless() {
        val locked = SecurityContext(locked = true)
        assertEquals(Decision.REQUIRE_UNLOCK, decide(Action.RecallMemory("x"), locked, false))
        assertEquals(Decision.ALLOW, decide(Action.RecallMemory("x"), locked.copy(voiceVerified = true), false))
        assertEquals(Decision.ALLOW, decide(Action.Calculate("1+1"), locked, false))
    }

    @Test fun lockedStrangerCannotChangeMemory() {
        val locked = SecurityContext(locked = true)
        assertEquals(Decision.REQUIRE_UNLOCK, decide(Action.Remember("x"), locked, false))
        assertEquals(Decision.ALLOW, decide(Action.Remember("x"), locked.copy(voiceVerified = true), false))
        assertEquals(Decision.ALLOW, decide(Action.Forget("x"), SecurityContext(), false))
    }

    @Test fun trimKeepsSystemAndCutsAtUser() {
        val h = mutableListOf(ChatMessage("system", "s"))
        repeat(10) {
            h += ChatMessage("user", "u$it")
            h += ChatMessage("assistant", toolCalls = listOf(ToolCall("c$it", function = FunctionCall("set_timer", "{}"))))
            h += ChatMessage("tool", "ok", toolCallId = "c$it")
            h += ChatMessage("assistant", "a$it")
        }
        trimHistory(h, 10)
        assertEquals("system", h[0].role)
        assertEquals("user", h[1].role)
        assertTrue(h.size - 1 <= 10)
        assertEquals("a9", h.last().content)
    }

    @Test fun trimNoopWhenShort() {
        val h = mutableListOf(ChatMessage("system", "s"), ChatMessage("user", "u"))
        trimHistory(h, 10)
        assertEquals(2, h.size)
    }
}
