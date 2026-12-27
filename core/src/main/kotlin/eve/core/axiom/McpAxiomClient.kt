package eve.core.axiom

import eve.core.EveJson
import eve.core.backup.BackupCrypto
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.SECONDS)
    .build()

/**
 * 엑시옴 엔진(MCP 서버)에 Streamable HTTP로 붙는 클라이언트.
 * 한 엔드포인트에 JSON-RPC를 POST하고, 응답은 JSON이든 SSE든 읽는다. 세션이 만료되면(404) 한 번 다시 연결한다.
 * 네트워크·서버·형식 문제는 AxiomUnavailable, 다시 보내도 안 될 요청(툴 오류, 잘못된 인자, 4xx)은 AxiomRejected.
 */
class McpAxiomClient(endpoint: String, private val apiKey: String, private val http: OkHttpClient = defaultHttp()) : AxiomClient {
    private val url = endpoint.trim()
    private val jsonType = "application/json".toMediaType()
    private val ids = AtomicLong(1)
    private val initLock = Mutex()

    /** 백업은 몇 MB까지 될 수 있어 보관함 호출만 더 기다린다. */
    private val slowHttp by lazy {
        http.newBuilder().readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).build()
    }
    private fun isVaultCall(body: JsonObject) =
        ((body["params"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content?.startsWith("vault_") == true

    @Volatile private var sessionId: String? = null
    @Volatile private var protocol: String? = null
    @Volatile private var serverVersion: String = "?"

    /** 툴이 isError로 답함. 공개 함수 밖으로는 AxiomRejected로 나간다. */
    private class ToolError(msg: String) : Exception(msg)

    private val retryable = setOf(401, 403, 404, 408, 429)

    // ---------------------------------------------------------------- HTTP

    private suspend fun post(body: JsonObject, withSession: Boolean = true): Triple<Int, Response?, String> {
        val b = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json, text/event-stream")
            .post(EveJson.encodeToString(JsonObject.serializer(), body).toRequestBody(jsonType))
        if (withSession) {
            sessionId?.let { b.header("Mcp-Session-Id", it) }
            protocol?.let { b.header("MCP-Protocol-Version", it) }
        }
        val call = try { (if (isVaultCall(body)) slowHttp else http).newCall(b.build()) } catch (e: IllegalArgumentException) {
            throw AxiomRejected("엑시옴 주소가 올바르지 않음")
        }
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(AxiomUnavailable("엑시옴 연결 실패: ${e.javaClass.simpleName}", e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use { Triple(it.code, it, it.body?.string().orEmpty()) } }
                    result.fold(
                        { if (cont.isActive) cont.resume(it) },
                        { e -> if (cont.isActive) cont.resumeWithException(AxiomUnavailable("엑시옴 응답 읽기 실패", e)) },
                    )
                }
            })
        }
    }

    private fun httpFail(code: Int): Nothing {
        if (code in 400..499 && code !in retryable) throw AxiomRejected("엑시옴이 요청을 거절함 $code")
        throw AxiomUnavailable("엑시옴 응답 $code")
    }

    /** 응답 본문(JSON 또는 SSE)에서 id가 맞는 JSON-RPC 응답을 찾는다. */
    private fun findResponse(contentType: String, text: String, id: Long): JsonObject {
        val messages: List<JsonElement> = if (contentType.startsWith("text/event-stream")) {
            sseData(text).mapNotNull { runCatching { EveJson.parseToJsonElement(it) }.getOrNull() }
        } else {
            val el = try { EveJson.parseToJsonElement(text) } catch (e: Exception) { throw AxiomUnavailable("엑시옴 응답 형식 오류", e) }
            if (el is JsonArray) el.toList() else listOf(el)
        }
        return messages.filterIsInstance<JsonObject>().firstOrNull { m ->
            (m["id"] as? JsonPrimitive)?.content == id.toString() && ("result" in m || "error" in m)
        } ?: throw AxiomUnavailable("엑시옴 응답 형식 오류")
    }

    private fun sseData(text: String): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out += buf.toString(); buf.clear() } }
        for (line in text.lineSequence()) {
            val l = line.trimEnd('\r')
            when {
                l.isEmpty() -> flush()
                l.startsWith("data:") -> { if (buf.isNotEmpty()) buf.append('\n'); buf.append(l.removePrefix("data:").removePrefix(" ")) }
            }
        }
        flush()
        return out
    }

    // ------------------------------------------------------------ JSON-RPC

    private fun request(method: String, params: JsonObject?, id: Long) = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id); put("method", method)
        if (params != null) put("params", params)
    }

    private suspend fun rpcOnce(method: String, params: JsonObject?, withSession: Boolean = true): Pair<JsonElement, Response> {
        val id = ids.getAndIncrement()
        val (code, resp, text) = post(request(method, params, id), withSession)
        if (code == 404 && withSession && sessionId != null) throw SessionExpired()
        if (code !in 200..299) httpFail(code)
        val msg = findResponse(resp!!.header("Content-Type").orEmpty(), text, id)
        (msg["error"] as? JsonObject)?.let { err ->
            val c = (err["code"] as? JsonPrimitive)?.intOrNull
            val m = (err["message"] as? JsonPrimitive)?.content ?: "알 수 없는 오류"
            if (c == -32601 || c == -32602 || c == -32600) throw AxiomRejected("엑시옴이 요청을 거절함: $m")
            throw AxiomUnavailable("엑시옴 오류: $m")
        }
        return msg["result"]!! to resp
    }

    private class SessionExpired : Exception()

    private suspend fun connect() {
        sessionId = null; protocol = null
        val params = buildJsonObject {
            put("protocolVersion", PROTOCOL)
            put("capabilities", JsonObject(emptyMap()))
            put("clientInfo", buildJsonObject { put("name", "eve"); put("version", "1") })
        }
        val (result, resp) = rpcOnce("initialize", params, withSession = false)
        val r = result as? JsonObject ?: throw AxiomUnavailable("엑시옴 응답 형식 오류")
        sessionId = resp.header("Mcp-Session-Id")
        protocol = (r["protocolVersion"] as? JsonPrimitive)?.content ?: PROTOCOL
        serverVersion = ((r["serverInfo"] as? JsonObject)?.get("version") as? JsonPrimitive)?.content ?: "?"
        val (code, _, _) = post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") })
        if (code !in 200..299) httpFail(code)
    }

    private suspend fun ensureConnected() = initLock.withLock { if (protocol == null) connect() }

    private suspend fun reconnect(staleSession: String?) = initLock.withLock { if (sessionId == staleSession) connect() }

    private suspend fun rpc(method: String, params: JsonObject? = null): JsonElement {
        ensureConnected()
        val used = sessionId
        return try {
            rpcOnce(method, params).first
        } catch (e: SessionExpired) {
            reconnect(used)
            try { rpcOnce(method, params).first } catch (e: SessionExpired) { throw AxiomUnavailable("엑시옴 세션을 열 수 없음") }
        }
    }

    /** 툴 호출. structuredContent가 있으면 그것을, 없으면 첫 텍스트를 JSON으로(안 되면 문자열로) 돌려준다. */
    private suspend fun tool(name: String, args: JsonElement?): JsonElement {
        val params = buildJsonObject {
            put("name", name)
            put("arguments", args as? JsonObject ?: JsonObject(emptyMap()))
        }
        val r = rpc("tools/call", params) as? JsonObject ?: throw AxiomUnavailable("엑시옴 응답 형식 오류")
        val text = (r["content"] as? JsonArray)?.firstNotNullOfOrNull { c ->
            (c as? JsonObject)?.takeIf { (it["type"] as? JsonPrimitive)?.content == "text" }?.get("text")?.jsonPrimitive?.content
        }
        if ((r["isError"] as? JsonPrimitive)?.content == "true") throw ToolError(text ?: "$name 실패")
        r["structuredContent"]?.let { return it }
        if (text == null) return JsonObject(emptyMap())
        return runCatching { EveJson.parseToJsonElement(text) }.getOrElse { JsonPrimitive(text) }
    }

    private suspend fun <T> rejectingToolErrors(f: suspend () -> T): T =
        try { f() } catch (e: ToolError) { throw AxiomRejected("엑시옴 툴 오류: ${e.message}") }

    private fun JsonElement.field(k: String): JsonElement? = (this as? JsonObject)?.get(k)
    private fun JsonElement.str(k: String): String? = (field(k) as? JsonPrimitive)?.takeIf { it.isString }?.content

    // ---------------------------------------------------------- AxiomClient

    /** 연결 테스트: 새로 initialize → tools/list. 툴 목록으로 쓸 수 있는 기능을 정한다. */
    override suspend fun health(): AxiomHealth {
        initLock.withLock { connect() }
        val tools = mutableSetOf<String>()
        var cursor: String? = null
        repeat(20) {
            val r = rpc("tools/list", cursor?.let { c -> buildJsonObject { put("cursor", c) } })
            (r.field("tools") as? JsonArray)?.forEach { t -> t.str("name")?.let(tools::add) }
            cursor = r.str("nextCursor") ?: return AxiomHealth(serverVersion, featuresFor(tools))
        }
        return AxiomHealth(serverVersion, featuresFor(tools))
    }

    override suspend fun submit(job: AxiomJob): String = rejectingToolErrors {
        val args = buildJsonObject {
            put("tool_name", job.kind)
            put("arguments", job.payload as? JsonObject ?: JsonObject(emptyMap()))
        }
        tool("submit_batch", args).str("task_id") ?: throw AxiomUnavailable("엑시옴 응답 형식 오류")
    }

    override suspend fun result(id: String): AxiomResult? {
        val taskArgs = buildJsonObject { put("task_id", id) }
        val status = try { tool("get_task_status", taskArgs).str("status") } catch (e: ToolError) { return AxiomResult("gone") }
        return when (status?.lowercase()) {
            in PENDING -> null
            "completed", "done", "succeeded", "success" -> {
                val r = try { tool("get_task_result", taskArgs) } catch (e: ToolError) { return AxiomResult("gone") }
                acknowledge(taskArgs)
                AxiomResult("done", r.field("result") ?: r)
            }
            else -> { acknowledge(taskArgs); AxiomResult("failed") }
        }
    }

    /** 회수 확인은 실패해도 결과는 이미 받았으니 넘어간다. */
    private suspend fun acknowledge(args: JsonObject) {
        try { tool("acknowledge_task", args) } catch (e: ToolError) { } catch (e: AxiomUnavailable) { } catch (e: AxiomRejected) { }
    }

    /** 데이터 조회: kind가 툴 이름, payload가 인자. */
    override suspend fun query(q: AxiomQuery): JsonElement = rejectingToolErrors { tool(q.kind, q.payload) }

    private suspend fun vault(name: String, args: JsonObject = JsonObject(emptyMap())): JsonElement =
        try { tool(name, args) } catch (e: ToolError) {
            throw if (EVE_KEY_ONLY in e.message.orEmpty()) AxiomNeedsEveKey() else AxiomUnavailable("엑시옴 보관함 오류: ${e.message}")
        }

    private fun badVault(): Nothing = throw AxiomUnavailable("엑시옴 보관함 응답 형식 오류")
    private fun item(e: JsonElement) = VaultItem(
        id = e.str("id") ?: badVault(),
        bytes = (e.field("bytes") as? JsonPrimitive)?.longOrNull ?: badVault(),
        createdAt = e.str("created_at") ?: badVault(),
        sha256 = e.str("sha256"),
    )

    override suspend fun vaultPut(sealed: ByteArray): VaultItem {
        val saved = item(vault("vault_put", buildJsonObject { put("content", Base64.getEncoder().encodeToString(sealed)) }))
        if (saved.sha256 != BackupCrypto.sha256(sealed)) throw AxiomUnavailable("올린 백업이 원본과 달라요")
        return saved
    }

    override suspend fun vaultList(): List<VaultItem> =
        (vault("vault_list").field("backups") as? JsonArray ?: badVault()).map(::item)

    override suspend fun vaultGet(id: String): ByteArray {
        val r = vault("vault_get", buildJsonObject { put("id", id) })
        val bytes = runCatching { Base64.getDecoder().decode(r.str("content")!!) }.getOrNull() ?: badVault()
        if (r.str("sha256") != BackupCrypto.sha256(bytes)) throw AxiomUnavailable("받은 백업이 원본과 달라요")
        return bytes
    }

    /** 서버에 남긴 빌레 데이터를 지운다. 예전 키면 암호화 전에 쓰던 백업 파일만 지울 수 있다(없으면 성공으로 본다). */
    override suspend fun deleteAll() {
        try {
            vault("vault_delete", buildJsonObject { put("all", true) })
        } catch (e: AxiomNeedsEveKey) {
            try { tool("delete_dataset", buildJsonObject { put("file", OLD_BACKUP_FILE) }) } catch (e: ToolError) { }
        }
    }

    companion object {
        const val PROTOCOL = "2025-06-18"
        const val OLD_BACKUP_FILE = "eve_memory_backup.csv"
        private const val EVE_KEY_ONLY = "빌레 전용 키로만"
        private val PENDING = setOf("pending", "queued", "running", "in_progress", "submitted", "working")
        private val QUERY_TOOLS = setOf("analyze_dataset", "filter_dataset", "group_dataset", "sort_dataset", "read_dataset_chunk")

        /** 엔진 툴 목록 → 앱 기능. 기능과 같은 이름의 툴이 있으면 그대로 켠다(비동기는 submit_batch가 있어야). */
        fun featuresFor(tools: Set<String>): Set<String> = buildSet {
            if (tools.containsAll(listOf("vault_put", "vault_list", "vault_get"))) add(AxiomFeature.BACKUP.wire)
            if (tools.any { it in QUERY_TOOLS }) add(AxiomFeature.DATA_QUERY.wire)
            val async = "submit_batch" in tools && "get_task_status" in tools && "get_task_result" in tools
            if (async) {
                for (f in listOf(AxiomFeature.ROUTINE_SUGGEST, AxiomFeature.MEMORY_TIDY)) if (f.wire in tools) add(f.wire)
            }
        }
    }
}
