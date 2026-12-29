package eve.core.voice

import eve.core.Agent
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.ToolSpec
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class HeardTest {
    @Test fun firstCandidateIsTextRestAreOthers() {
        val h = heardFrom(listOf("엄마 한태 문자", "엄마한테 문자", "엄마 한대 문자"))!!
        assertEquals("엄마 한태 문자", h.text)
        assertEquals(listOf("엄마한테 문자", "엄마 한대 문자"), h.others)
    }

    @Test fun dropsBlankAndSameCandidates() {
        val h = heardFrom(listOf(" ", "불 켜줘", "불 켜줘 ", "불 꺼줘", ""))!!
        assertEquals("불 켜줘", h.text)
        assertEquals(listOf("불 꺼줘"), h.others)
    }

    @Test fun nothingHeardIsNull() {
        assertNull(heardFrom(null))
        assertNull(heardFrom(listOf("", "  ")))
    }

    @Test fun noteListsOtherCandidates() {
        val note = Heard("엄마 한태 문자", listOf("엄마한테 문자")).note()
        assertTrue(note.contains("\"엄마한테 문자\""), note)
        assertFalse(Heard("불 켜줘").note().contains("다른 후보"))
    }

    @Test fun wakeNameIsRemovedFromEveryCandidate() {
        val h = Heard("빌레야, 불 켜줘", listOf("빌레야 불 꺼줘", "빌레 불 켜줘", "빌레")).withoutName("빌레")
        assertEquals(Heard("불 켜줘", listOf("불 꺼줘")), h)
        assertEquals("", Heard("빌레", listOf("빌레 시간")).withoutName("빌레").text) // 이름만 들었으면 다시 듣게 빈 글
    }

    @Test fun agentGetsNoteOnlyForThatTurnAndHistoryKeepsText() = runTest {
        val seen = mutableListOf<List<ChatMessage>>()
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
                seen += messages
                return ChatMessage("assistant", "ok")
            }
        }
        val history = mutableListOf<ChatMessage>()
        val note = Heard("지하철 가", listOf("지하철 가줘")).note()
        Agent(client, { "x" }, heardNote = note).run(history, "지하철 가")
        Agent(client, { "x" }).run(history, "타자로 친 말")
        assertTrue(seen[0][0].content!!.contains("지하철 가줘"))
        assertFalse(seen[1].any { it.content.orEmpty().contains("지하철 가줘") })
        assertEquals("지하철 가", history.first { it.role == "user" }.content)
    }
}
