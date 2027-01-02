package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** 평소 모델 → 예비 모델 → 예비 서비스(다른 회사). */
class BackupServiceTest {
    private val asked = mutableListOf<String>()
    private val bodies = mutableMapOf<String, String>()
    private val fail = mutableMapOf<String, Int>()
    private fun server(key: String) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                assertEquals("Bearer $key", request.getHeader("Authorization"), "키는 제 회사에만 간다")
                val body = request.body.readUtf8()
                val model = Regex("\"model\":\"([^\"]+)\"").find(body)!!.groupValues[1]
                synchronized(asked) { asked += model; bodies[model] = body }
                fail[model]?.let { return MockResponse().setResponseCode(it) }
                return MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"choices":[{"message":{"role":"assistant","content":"$model"}}]}""")
            }
        }
        start()
    }
    private lateinit var home: MockWebServer
    private lateinit var other: MockWebServer
    private val mainHold = FallbackHold()
    private val fbHold = FallbackHold()

    @BeforeEach fun up() { home = server("k1"); other = server("k2") }
    @AfterEach fun down() { home.shutdown(); other.shutdown() }

    private fun client(fallback: String = "fb", on: Boolean = true) = chatClientFor(
        home.url("/v1").toString(), "k1", "main", fallback, mainHold, {},
        service = if (on) BackupService(other.url("/v1").toString(), "k2", "svc") else null, fallbackHold = fbHold,
    )
    private fun FallbackChatClient.ask(vararg m: ChatMessage = arrayOf(ChatMessage("user", "hi"))) =
        runBlocking { complete(m.toList(), emptyList()).content }

    @Test fun goesInOrderOnlyAsFarAsNeeded() {
        assertEquals("main", client().ask())
        fail["main"] = 429
        assertEquals("fb", client().ask())
        assertEquals(listOf("main", "main", "fb"), asked)
    }

    @Test fun serviceAnswersWhenBothAreUsedUpAndNextTimeAtOnce() {
        fail["main"] = 429; fail["fb"] = 429
        val c = client()
        assertEquals("svc", c.ask())
        assertEquals("한도를 다 써서 예비 모델(svc)이 답했어요", c.fallbackNote())
        assertEquals("svc", client().ask())
        assertEquals(listOf("main", "fb", "svc", "svc"), asked)
    }

    @Test fun worksWithoutFallbackModel() {
        fail["main"] = 503
        assertEquals("svc", client(fallback = "").ask())
    }

    @Test fun retiredFallbackModelIsSkippedButWrongMainNameIsTold() {
        fail["main"] = 429; fail["fb"] = 404
        assertEquals("svc", client().ask())
        assertFalse(fbHold.active())
        mainHold.reset(); fail["main"] = 404; asked.clear()
        assertEquals(404, assertFailsWith<ChatApiException> { client().ask() }.code)
        assertEquals(listOf("main"), asked)
    }

    @Test fun allUsedUpEndsWithOneClearError() {
        listOf("main", "fb", "svc").forEach { fail[it] = 429 }
        val e = assertFailsWith<ChatApiException> { client().ask() }
        assertEquals(429, e.code)
        assertTrue("한도를 다 썼어요" in e.userMessage)
        assertEquals(listOf("main", "fb", "svc"), asked)
    }

    @Test fun nothingLeavesWithoutService() {
        fail["main"] = 429; fail["fb"] = 429
        assertFailsWith<ChatApiException> { client(on = false).ask() }
        assertFalse("svc" in asked)
    }

    @Test fun otherCompanyDoesNotGetGeminiSignature() {
        val call = ChatMessage("assistant", null, listOf(ToolCall("c1", function = FunctionCall("x", "{}"),
            extraContent = buildJsonObject { put("thought_signature", "SIG") })))
        fail["main"] = 429; fail["fb"] = 429
        client().ask(ChatMessage("user", "hi"), call, ChatMessage("tool", "ok", toolCallId = "c1"))
        assertTrue("SIG" in bodies["fb"]!!)
        assertFalse("extra_content" in bodies["svc"]!!)
        assertTrue("\"id\":\"c1\"" in bodies["svc"]!!)
    }

    @Test fun lightWorkUsesServiceLast() {
        fail["fb"] = 429; fail["main"] = 429
        try {
            val c = lightClientFor(home.url("/v1").toString(), "k1", "main", "fb", fbHold,
                BackupService(other.url("/v1").toString(), "k2", "svc"))
            assertEquals("svc", runBlocking { c.complete(listOf(ChatMessage("user", "hi")), emptyList()).content })
            assertEquals(listOf("fb", "main", "svc"), asked)
        } finally { FallbackHold.shared.reset() }
    }

    @Test fun offUnlessAllThreeAreFilled() {
        assertNull(BackupService.of("https://a", " ", "m"))
        assertNull(BackupService.of("", "k", "m"))
        assertNull(BackupService.of("https://a", "k", ""))
        assertEquals(BackupService("https://a", "k", "m"), BackupService.of(" https://a ", "k ", "m"))
    }
}
