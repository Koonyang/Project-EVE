package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Test

class LightClientTest {
    /** 모델별로 부른 순서를 돌려준다. [used]에 든 모델은 한도 초과. */
    private fun asked(fallback: String, used: String?, times: Int = 1, hold: FallbackHold = FallbackHold()): List<String> {
        val models = mutableListOf<String>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val model = Regex("\"model\":\"([^\"]+)\"").find(request.body.readUtf8())!!.groupValues[1]
                    synchronized(models) { models += model }
                    return if (model == used) MockResponse().setResponseCode(429)
                    else MockResponse().setHeader("Content-Type", "application/json")
                        .setBody("""{"choices":[{"message":{"role":"assistant","content":"답"}}]}""")
                }
            }
            server.start()
            repeat(times) {
                val c = lightClientFor(server.url("/v1").toString(), "k", "main", fallback, hold)
                assertEquals("답", runBlocking { c.complete(listOf(ChatMessage("user", "hi")), emptyList()).content })
            }
        }
        return models
    }

    @Test fun usesFallbackModelFirst() = assertEquals(listOf("light"), asked("light", null))

    @Test fun mainModelWhenNoFallback() = assertEquals(listOf("main"), asked(" ", null))

    @Test fun mainModelCoversAndChatHoldIsUntouched() {
        val hold = FallbackHold()
        assertEquals(listOf("light", "main", "main"), asked("light", "light", times = 2, hold = hold))
        assertTrue(hold.active())
        assertFalse(FallbackHold.shared.active())
    }
}
