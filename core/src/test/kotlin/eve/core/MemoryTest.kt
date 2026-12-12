package eve.core

import java.time.ZonedDateTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MemoryTest {
    @Test fun addDedupesAndCaps() {
        var l = MemoryList.add(emptyList(), " 이름은 수현 ")
        l = MemoryList.add(l, "이름은 수현")
        assertEquals(listOf("이름은 수현"), l)
        repeat(MemoryList.MAX_ITEMS + 5) { l = MemoryList.add(l, "사실 $it") }
        assertEquals(MemoryList.MAX_ITEMS, l.size)
        assertEquals("사실 ${MemoryList.MAX_ITEMS + 4}", l.last())
    }

    @Test fun removeBySubstring() {
        val (kept, gone) = MemoryList.remove(listOf("커피는 아이스 아메리카노", "이름은 수현"), "커피")
        assertEquals(listOf("이름은 수현"), kept)
        assertEquals(listOf("커피는 아이스 아메리카노"), gone)
    }

    @Test fun parsesTools() {
        assertEquals(Action.Remember("고양이 이름은 보리"), ToolParser.parse("remember", """{"fact":"고양이 이름은 보리"}""").getOrThrow())
        assertEquals(Action.Forget("보리"), ToolParser.parse("forget", """{"fact":"보리"}""").getOrThrow())
    }

    @Test fun promptIncludesMemoriesAndChatRules() {
        val now = ZonedDateTime.parse("2026-12-11T09:00+09:00[Asia/Seoul]")
        val p = systemPrompt(now, Locale.KOREA, memories = listOf("이름은 수현"))
        assertTrue(p.contains("- 이름은 수현"))
        assertTrue(p.contains("remember"))
        assertFalse(systemPrompt(now, Locale.KOREA).contains("기억하는 것:"))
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
