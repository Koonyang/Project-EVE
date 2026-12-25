package eve.core

import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Test

class WarmUpTest {
    /** 미리 연 연결을 첫 AI 요청이 그대로 쓰고, 키는 미리 보내지 않는다. */
    @Test fun firstRequestReusesTheConnection() = MockWebServer().use { server ->
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"네"}}]}"""))
        val http = OkHttpClient()
        val base = server.url("/v1").toString()
        warmUpConnection(base, http)
        val warm = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("HEAD /", "${warm.method} ${warm.path}")
        assertNull(warm.getHeader("Authorization"))
        val end = System.currentTimeMillis() + 5_000
        while (http.connectionPool.idleConnectionCount() == 0 && System.currentTimeMillis() < end) Thread.sleep(5)
        runBlocking { OpenAiChatClient(base, "k", "m", http).complete(listOf(ChatMessage("user", "안녕")), emptyList()) }
        assertEquals(1, server.takeRequest().sequenceNumber, "같은 연결의 두 번째 요청")
    }

    @Test fun badAddressIsIgnored() = warmUpConnection("주소 아님")
}
