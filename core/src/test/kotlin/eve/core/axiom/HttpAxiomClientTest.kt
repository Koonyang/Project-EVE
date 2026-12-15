package eve.core.axiom

import eve.core.EveJson
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class HttpAxiomClientTest {
    private val server = MockWebServer().apply { start() }
    @AfterEach fun tearDown() = runCatching { server.shutdown() }.let { }
    private fun client(base: String = server.url("/").toString(), http: OkHttpClient = defaultHttp()) = HttpAxiomClient(base, "k", http)
    private fun ok(body: String) = MockResponse().setResponseCode(200).setBody(body)

    @Test fun sendsBearerAndSchema() = runTest {
        server.enqueue(ok("""{"id":"j1","extra":1}"""))
        assertEquals("j1", client().submit(AxiomJob("routine_suggest", payload = JsonNull)))
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v1/jobs", req.path)
        assertEquals("Bearer k", req.getHeader("Authorization"))
        val body = EveJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(1, body["schema"]!!.jsonPrimitive.int)
        assertEquals("routine_suggest", body["kind"]!!.jsonPrimitive.content)
    }

    @Test fun resultPendingIsNullDoneReturns() = runTest {
        server.enqueue(ok("""{"status":"running"}"""))
        server.enqueue(ok("""{"status":"done","result":{"a":1}}"""))
        server.enqueue(ok("""{"status":"failed"}"""))
        val c = client()
        assertNull(c.result("j1"))
        assertEquals("/v1/jobs/j1", server.takeRequest().path)
        val r = c.result("j1")!!
        assertEquals("done", r.status)
        assertEquals(1, r.result!!.jsonObject["a"]!!.jsonPrimitive.int)
        assertEquals("failed", c.result("j1")!!.status)
    }

    @Test fun healthBackupDelete() = runTest {
        server.enqueue(ok("""{"version":"0.3","features":["backup"]}"""))
        server.enqueue(ok(""))
        server.enqueue(ok(""))
        val c = client()
        assertEquals(setOf("backup"), c.health().features)
        c.backup("""{"items":[]}""")
        c.deleteAll()
        assertEquals("/v1/health", server.takeRequest().path)
        server.takeRequest().let { assertEquals("PUT", it.method); assertEquals("/v1/backup/memory", it.path); assertEquals("""{"items":[]}""", it.body.readUtf8()) }
        server.takeRequest().let { assertEquals("DELETE", it.method); assertEquals("/v1/data", it.path) }
    }

    @Test fun resultOddResponsesAreTerminalNotErrors() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(ok("""{"state":"done"}"""))
        server.enqueue(ok("""{"status":"cancelled"}"""))
        val c = client()
        assertEquals("gone", c.result("a")!!.status)
        assertEquals("failed", c.result("b")!!.status)
        assertEquals("failed", c.result("c")!!.status)
    }

    @Test fun submitClientErrorIsRejected() = runTest {
        server.enqueue(MockResponse().setResponseCode(400))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(429))
        val c = client()
        assertFailsWith<AxiomRejected> { c.submit(AxiomJob("k", payload = JsonNull)) }
        assertFailsWith<AxiomUnavailable> { c.submit(AxiomJob("k", payload = JsonNull)) }
        assertFailsWith<AxiomUnavailable> { c.submit(AxiomJob("k", payload = JsonNull)) }
    }

    @Test fun non2xxThrowsUnavailable() = runTest {
        for (code in listOf(500, 401, 404)) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertFailsWith<AxiomUnavailable> { client().health() }
        }
    }

    @Test fun malformedBodyThrowsUnavailable() = runTest {
        server.enqueue(ok("<html>"))
        assertFailsWith<AxiomUnavailable> { client().health() }
    }

    @Test fun slowServerTimesOut() = runTest {
        server.enqueue(ok("{}").setBodyDelay(30, TimeUnit.SECONDS))
        val fast = OkHttpClient.Builder().readTimeout(1, TimeUnit.SECONDS).build()
        assertFailsWith<AxiomUnavailable> { client(http = fast).health() }
    }

    @Test fun cancellationStopsBlockingCall() = kotlinx.coroutines.runBlocking {
        server.enqueue(ok("{}").setBodyDelay(30, TimeUnit.SECONDS))
        val t0 = System.nanoTime()
        assertFailsWith<kotlinx.coroutines.TimeoutCancellationException> {
            kotlinx.coroutines.withTimeout(300) { client().health() }
        }
        kotlin.test.assertTrue((System.nanoTime() - t0) / 1_000_000 < 2_000, "취소 후에도 호출이 계속됨")
    }

    @Test fun baseUrlTrailingSlashOk() = runTest {
        server.enqueue(ok("""{"version":"1"}"""))
        server.enqueue(ok("""{"version":"1"}"""))
        client(server.url("/").toString()).health()
        client(server.url("/").toString().trimEnd('/')).health()
        assertEquals("/v1/health", server.takeRequest().path)
        assertEquals("/v1/health", server.takeRequest().path)
    }

    @Test fun unreachableHostThrowsUnavailable() = runTest {
        server.shutdown()
        assertFailsWith<AxiomUnavailable> { client().health() }
    }
}
