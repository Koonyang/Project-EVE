package eve.core.memory

import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.ToolSpec
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TalkKeeperTest {
    private class Mem(var text: String? = null) : TalkStore {
        override fun read() = text
        override fun write(json: String?) { text = json }
    }
    private class Ai(val reply: suspend (Int) -> String) : ChatClient {
        val asked = mutableListOf<String>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
            asked += messages.last().content!!
            return ChatMessage("assistant", reply(asked.size))
        }
    }
    private var on = true
    private fun talk(vararg t: String) = t.flatMap { listOf(ChatMessage("user", it), ChatMessage("assistant", "네")) }
    private fun TestScope.keeper(ai: ChatClient?, store: TalkStore = Mem()) =
        TalkKeeper(store, this, enabled = { on }, client = { ai }, now = { 1000 + testScheduler.currentTime })
    private fun TalkKeeper.texts() = book.value.items.map { it.text }

    @Test fun summarizesAfterThreeQuietMinutes() = runTest {
        val ai = Ai { "요약$it" }
        val k = keeper(ai)
        k.answered(talk("하나"))
        advanceTimeBy(179_000); runCurrent()
        k.answered(talk("하나", "둘"))
        advanceTimeBy(179_000); runCurrent()
        assertEquals(0, ai.asked.size)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(listOf("요약1"), k.texts())
    }

    @Test fun plainCommandsAreNotSummarized() = runTest {
        val ai = Ai { "요약$it" }
        val k = keeper(ai)
        fun command(t: String) = listOf(ChatMessage("user", t),
            ChatMessage("assistant", "", listOf(eve.core.ToolCall("1", function = eve.core.FunctionCall("device_control", "{}")))),
            ChatMessage("tool", "손전등 켬", toolCallId = "1"), ChatMessage("assistant", "손전등 켰어요."))
        k.answered(command("손전등 켜줘")); advanceUntilIdle()
        assertEquals(0, ai.asked.size)
        k.answered(command("손전등 켜줘") + talk("나 이사 가")); advanceUntilIdle()
        assertEquals(listOf("요약1"), k.texts())
    }

    @Test fun continuedTalkUpdatesSameSummaryWithPrevious() = runTest {
        val ai = Ai { "요약$it" }
        val k = keeper(ai)
        k.answered(talk("하나")); advanceUntilIdle()
        assertEquals("", k.promptBlock())
        k.answered(talk("둘")); k.end(); advanceUntilIdle()
        assertEquals(listOf("요약2"), k.texts())
        assertTrue("요약1" in ai.asked[1])
        assertTrue("요약2" in k.promptBlock())
    }

    @Test fun endDoesNotSummarizeTwiceOrEmpty() = runTest {
        val ai = Ai { "요약" }
        val k = keeper(ai)
        k.end(); k.answered(talk("하나")); advanceUntilIdle(); k.end(); advanceUntilIdle()
        assertEquals(1, ai.asked.size)
    }

    @Test fun untrustedVoiceBlocksOnlyThatTalk() = runTest {
        val k = keeper(Ai { "요약" })
        k.answered(talk("하나")); k.heard(trusted = false); k.answered(talk("둘")); k.end(); advanceUntilIdle()
        assertEquals(emptyList(), k.texts())
        k.heard(trusted = true); k.answered(talk("셋")); k.end(); advanceUntilIdle()
        assertEquals(listOf("요약"), k.texts())
    }

    @Test fun lateSummaryIsDroppedAfterForgetClearOrOff() = runTest {
        val acts = listOf<(TalkKeeper) -> Unit>({ it.forget(listOf("여행")) }, { it.clear() }, { on = false; it.clear() })
        for (act in acts) {
            on = true
            val gate = CompletableDeferred<Unit>()
            val store = Mem()
            val k = keeper(Ai { gate.await(); "여행 요약" }, store)
            k.answered(talk("여행")); k.end(); runCurrent()
            act(k); gate.complete(Unit); advanceUntilIdle()
            assertEquals(emptyList(), k.texts())
            assertEquals(TalkBook(), Talks.decode(store.text))
        }
    }

    @Test fun forgetRemovesOldAndStopsCurrentTalk() = runTest {
        val old = TalkBook(listOf(TalkSummary("a", 1, 1, "제주 여행 얘기"), TalkSummary("b", 1, 1, "저녁 메뉴")))
        val k = keeper(Ai { "제주" }, Mem(Talks.encode(old)))
        k.answered(talk("제주")); k.forget(listOf("제주 여행")); k.answered(talk("제주", "응")); k.end(); advanceUntilIdle()
        assertEquals(listOf("저녁 메뉴"), k.texts())
    }

    @Test fun olderOverlappingSummaryLoses() = runTest {
        val first = CompletableDeferred<Unit>()
        val k = keeper(Ai { n -> if (n == 1) { first.await(); "옛것" } else "새것" })
        k.answered(talk("하나")); advanceTimeBy(181_000); runCurrent()
        k.answered(talk("하나", "둘")); k.end(); runCurrent()
        first.complete(Unit); advanceUntilIdle()
        assertEquals(listOf("새것"), k.texts())
    }

    @Test fun failureIsQuietAndNotRetried() = runTest {
        val ai = Ai { throw ChatApiException("한도") }
        val k = keeper(ai)
        k.answered(talk("하나")); advanceUntilIdle(); k.end(); advanceUntilIdle()
        assertEquals(1, ai.asked.size)
        assertEquals(emptyList(), k.texts())
    }

    @Test fun offOrNoClientOrBrokenFile() = runTest {
        val ai = Ai { "요약" }
        on = false
        keeper(ai).run { answered(talk("하나")); end() }
        advanceUntilIdle()
        assertEquals(0, ai.asked.size)
        on = true
        val k = keeper(null, Mem("깨짐"))
        k.answered(talk("하나")); k.end(); advanceUntilIdle()
        assertEquals(emptyList(), k.texts())
    }
}
