package eve.core.axiom

import eve.core.EveJson
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** 가짜 MCP 서버: 메서드/툴 이름별로 응답을 정한다. */
class McpAxiomClientTest {
    private val server = MockWebServer().apply { start() }
    @AfterEach fun tearDown() = runCatching { server.shutdown() }.let { }

    private val log = mutableListOf<Pair<String, JsonObject>>()   // (method 또는 tools/call:이름, 요청)
    private val headers = mutableListOf<RecordedRequest>()
    var sse = false
    var session = "s1"
    var expireOnce = false
    var tools: List<String> = listOf("vault_put", "vault_list", "vault_get", "analyze_dataset", "submit_batch", "get_task_status", "get_task_result", "acknowledge_task")
    val toolReplies = mutableMapOf<String, ArrayDeque<Pair<Boolean, String>>>()   // 이름 → (isError, 텍스트)

    private fun reply(name: String, text: String, error: Boolean = false) =
        toolReplies.getOrPut(name) { ArrayDeque() }.addLast(error to text)

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                headers += request
                val body = EveJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                val method = body["method"]!!.jsonPrimitive.content
                val id = body["id"]
                if (method != "initialize" && request.getHeader("Mcp-Session-Id") != session) return MockResponse().setResponseCode(404)
                if (expireOnce && method == "tools/call") { expireOnce = false; session = "s2"; return MockResponse().setResponseCode(404) }
                if (id == null) { log += method to body; return MockResponse().setResponseCode(202) }
                val result: String = when (method) {
                    "initialize" -> """{"protocolVersion":"2025-06-18","capabilities":{},"serverInfo":{"name":"axiom","version":"2.1"}}"""
                    "tools/list" -> {
                        val cursor = body["params"]?.jsonObject?.get("cursor")?.jsonPrimitive?.content
                        val (page, next) = if (cursor == null) tools.take(3) to "p2" else tools.drop(3) to null
                        """{"tools":[${page.joinToString(",") { """{"name":"$it"}""" }}]${next?.let { ""","nextCursor":"$it"""" } ?: ""}}"""
                    }
                    "tools/call" -> {
                        val name = body["params"]!!.jsonObject["name"]!!.jsonPrimitive.content
                        log += "tools/call:$name" to body
                        val (err, text) = toolReplies[name]?.removeFirstOrNull() ?: (false to """{"success":true}""")
                        val esc = EveJson.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(text))
                        """{"content":[{"type":"text","text":$esc}],"isError":$err}"""
                    }
                    else -> return json("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"no"}}""")
                }
                if (method != "initialize" && method != "tools/call") log += method to body
                val msg = """{"jsonrpc":"2.0","id":$id,"result":$result}"""
                val resp = if (sse) MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream")
                    .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\nevent: message\ndata: $msg\n\n")
                else json(msg)
                return if (method == "initialize") resp.setHeader("Mcp-Session-Id", session) else resp
            }
        }
    }

    private fun json(s: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(s)
    private fun client(http: OkHttpClient = defaultHttp()) = McpAxiomClient(server.url("/mcp").toString(), "k", http)
    private fun calls() = log.map { it.first }

    @Test fun healthDoesHandshakeAndMapsTools() = runTest {
        val h = client().health()
        assertEquals("2.1", h.version)
        assertEquals(setOf("backup", "data_query"), h.features)
        assertEquals(listOf("notifications/initialized", "tools/list", "tools/list"), calls())
        val first = headers.first()
        assertEquals("/mcp", first.path)
        assertEquals("POST", first.method)
        assertEquals("Bearer k", first.getHeader("Authorization"))
        assertTrue(first.getHeader("Accept")!!.contains("text/event-stream"))
        assertNull(first.getHeader("Mcp-Session-Id"))
        assertEquals("s1", headers[1].getHeader("Mcp-Session-Id"))
        assertEquals("2025-06-18", headers[1].getHeader("MCP-Protocol-Version"))
    }

    @Test fun sseResponsesAreRead() = runTest {
        sse = true
        assertEquals("2.1", client().health().version)
    }

    @Test fun sameNamedToolTurnsFeatureOn() {
        assertEquals(setOf("routine_suggest"), McpAxiomClient.featuresFor(setOf("routine_suggest", "submit_batch", "get_task_status", "get_task_result")))
        assertEquals(emptySet(), McpAxiomClient.featuresFor(setOf("routine_suggest")))
    }

    @Test fun submitUsesSubmitBatch() = runTest {
        reply("submit_batch", """{"success":true,"task_id":"t1"}""")
        val payload = buildJsonObject { put("file", "a.csv") }
        assertEquals("t1", client().submit(AxiomJob("analyze_dataset", payload = payload)))
        val args = log.last().second["params"]!!.jsonObject["arguments"]!!.jsonObject
        assertEquals("analyze_dataset", args["tool_name"]!!.jsonPrimitive.content)
        assertEquals("a.csv", args["arguments"]!!.jsonObject["file"]!!.jsonPrimitive.content)
    }

    @Test fun submitToolErrorIsRejected() = runTest {
        reply("submit_batch", "비동기 실행을 지원하지 않는 도구입니다: routine_suggest", error = true)
        assertFailsWith<AxiomRejected> { client().submit(AxiomJob("routine_suggest", payload = JsonNull)) }
    }

    @Test fun resultFlow() = runTest {
        reply("get_task_status", """{"task_id":"t1","status":"running"}""")
        reply("get_task_status", """{"task_id":"t1","status":"completed"}""")
        reply("get_task_result", """{"result":{"a":1}}""")
        reply("get_task_status", """{"task_id":"t2","status":"failed"}""")
        reply("get_task_status", "작업을 찾을 수 없습니다.", error = true)
        val c = client()
        assertNull(c.result("t1"))
        val r = c.result("t1")!!
        assertEquals("done", r.status)
        assertEquals(1, r.result!!.jsonObject["a"]!!.jsonPrimitive.int)
        assertEquals("failed", c.result("t2")!!.status)
        assertEquals("gone", c.result("t3")!!.status)
        val toolCalls = calls().filter { it.startsWith("tools/call:") }.map { it.removePrefix("tools/call:") }
        assertEquals(listOf("get_task_status", "get_task_status", "get_task_result", "acknowledge_task",
            "get_task_status", "acknowledge_task", "get_task_status"), toolCalls)
    }

    private fun args(tool: String) = log.last { it.first == "tools/call:$tool" }.second["params"]!!.jsonObject["arguments"]!!.jsonObject

    @Test fun vaultPutListGet() = runTest {
        val bytes = byteArrayOf(0, -1, 7)
        val b64 = java.util.Base64.getEncoder().encodeToString(bytes)
        val sha = eve.core.backup.BackupCrypto.sha256(bytes)
        reply("vault_put", """{"id":"a","sha256":"$sha","bytes":3,"created_at":"2026-12-27T03:10:00Z"}""")
        reply("vault_list", """{"backups":[{"id":"a","bytes":3,"created_at":"2026-12-27T03:10:00Z"}]}""")
        reply("vault_get", """{"id":"a","sha256":"$sha","content":"$b64"}""")
        val c = client()
        assertEquals("a", c.vaultPut(bytes).id)
        assertEquals(b64, args("vault_put")["content"]!!.jsonPrimitive.content)
        assertEquals(listOf(VaultItem("a", 3, "2026-12-27T03:10:00Z")), c.vaultList())
        assertEquals(bytes.toList(), c.vaultGet("a").toList())
    }

    @Test fun vaultHashMismatchAndWrongKey() = runTest {
        reply("vault_put", """{"id":"a","sha256":"00","bytes":1,"created_at":"x"}""")
        reply("vault_get", """{"id":"a","sha256":"00","content":"AA=="}""")
        reply("vault_list", "보관함은 빌레 전용 키로만 쓸 수 있습니다.", error = true)
        val c = client()
        assertFailsWith<AxiomUnavailable> { c.vaultPut(ByteArray(1)) }
        assertFailsWith<AxiomUnavailable> { c.vaultGet("a") }
        assertFailsWith<AxiomNeedsEveKey> { c.vaultList() }
    }

    @Test fun deleteAllClearsVaultOrOldFile() = runTest {
        val c = client()
        c.deleteAll()
        assertEquals("true", args("vault_delete")["all"]!!.jsonPrimitive.content)
        assertTrue(calls().none { it == "tools/call:delete_dataset" })
        reply("vault_delete", "보관함은 빌레 전용 키로만 쓸 수 있습니다.", error = true)
        reply("delete_dataset", "없는 파일", error = true)
        c.deleteAll()
        assertEquals(McpAxiomClient.OLD_BACKUP_FILE, args("delete_dataset")["file"]!!.jsonPrimitive.content)
    }

    @Test fun queryCallsNamedTool() = runTest {
        reply("analyze_dataset", """{"success":true,"rows":3}""")
        val a = client().query(AxiomQuery("analyze_dataset", payload = buildJsonObject { put("file", "x.csv") }))
        assertEquals(3, a.jsonObject["rows"]!!.jsonPrimitive.int)
    }

    @Test fun expiredSessionReconnectsOnce() = runTest {
        reply("submit_batch", """{"task_id":"t9"}""")
        expireOnce = true
        val c = client()
        c.health()
        assertEquals("t9", c.submit(AxiomJob("analyze_dataset", payload = JsonNull)))
        assertEquals("s2", headers.last().getHeader("Mcp-Session-Id"))
    }

    @Test fun httpErrorsMap() = runTest {
        for ((code, rejected) in listOf(500 to false, 401 to false, 400 to true)) {
            server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(code) }
            if (rejected) assertFailsWith<AxiomRejected> { client().health() } else assertFailsWith<AxiomUnavailable> { client().health() }
        }
    }

    @Test fun malformedBodyIsUnavailable() = runTest {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = json("<html>") }
        assertFailsWith<AxiomUnavailable> { client().health() }
    }

    @Test fun slowServerTimesOut() = runTest {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = json("{}").setBodyDelay(30, TimeUnit.SECONDS) }
        val fast = OkHttpClient.Builder().readTimeout(1, TimeUnit.SECONDS).build()
        assertFailsWith<AxiomUnavailable> { client(fast).health() }
    }

    @Test fun cancellationStopsBlockingCall() = kotlinx.coroutines.runBlocking {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = json("{}").setBodyDelay(30, TimeUnit.SECONDS) }
        val t0 = System.nanoTime()
        assertFailsWith<kotlinx.coroutines.TimeoutCancellationException> { kotlinx.coroutines.withTimeout(300) { client().health() } }
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2_000, "취소 후에도 호출이 계속됨")
    }

    @Test fun unreachableHostIsUnavailable() = runTest {
        server.shutdown()
        assertFailsWith<AxiomUnavailable> { client().health() }
    }
}
