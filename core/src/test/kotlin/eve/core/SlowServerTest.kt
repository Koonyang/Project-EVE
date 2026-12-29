package eve.core

import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.Test

/** 응답 없는 서버. */
class SlowServerTest {
    private val hasty = OkHttpClient.Builder().readTimeout(Duration.ofMillis(300)).build()
    private val ask = listOf(ChatMessage("user", "안녕"))

    @Test fun silentServerGoesToTheFallback() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.start()
            val fallback = object : ChatClient {
                override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>) = ChatMessage("assistant", "예비 답")
            }
            val c = FallbackChatClient(OpenAiChatClient(server.url("/v1").toString(), "k", "m", hasty), fallback)
            assertEquals("예비 답", c.complete(ask, emptyList()) {}.content)
            assertTrue("과부하" in c.fallbackNote()!!)
        }
    }

    /** 쓰다가 멈춘 답은 이미 읽어 줬을 수 있어 다른 모델로 처음부터 다시 쓰지 않는다. */
    @Test fun answerCutMidwayIsNotRestarted() = runBlocking {
        MockWebServer().use { server ->
            val first = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"안\"}}]}\n\n"
            val pad = ":" + "x".repeat(8192 - first.toByteArray().size - 3) + "\n\n"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(pad + first + "data: [DONE]\n\n")
                .throttleBody(8192, 5, TimeUnit.SECONDS))
            server.start()
            val seen = mutableListOf<String>()
            val e = assertFailsWith<ChatApiException> { OpenAiChatClient(server.url("/v1").toString(), "k", "m", hasty).complete(ask, emptyList()) { seen += it } }
            assertEquals(listOf("안"), seen)
            assertNull(e.code)
        }
    }

    @Test fun harderThinkingWaitsLonger() =
        assertTrue(backupWait(ThinkingEffort.AUTO) < backupWait(ThinkingEffort.MEDIUM) && backupWait(ThinkingEffort.MEDIUM) < backupWait(ThinkingEffort.HIGH))
}
