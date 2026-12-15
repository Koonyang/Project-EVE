package eve.core.axiom

import eve.core.EveJson
import java.util.concurrent.TimeUnit
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Response
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.SECONDS)
    .build()

/** 엑시옴 서버 HTTP 구현. 네트워크·서버·형식 문제는 AxiomUnavailable, 다시 보내도 안 될 4xx는 AxiomRejected. */
class HttpAxiomClient(baseUrl: String, private val apiKey: String, private val http: OkHttpClient = defaultHttp()) : AxiomClient {
    private val base = baseUrl.trimEnd('/')
    private val jsonType = "application/json".toMediaType()

    @Serializable private data class IdBody(val id: String)
    @Serializable private data class AnswerBody(val answer: JsonElement)

    private val retryable = setOf(401, 403, 404, 408, 429)

    private suspend fun call(method: String, path: String, body: RequestBody? = null): String {
        val (code, text) = raw(method, path, body)
        if (code in 200..299) return text
        fail(code)
    }

    private fun fail(code: Int): Nothing {
        if (code in 400..499 && code !in retryable) throw AxiomRejected("엑시옴이 요청을 거절함 $code")
        throw AxiomUnavailable("엑시옴 응답 $code")
    }

    /** 코루틴이 취소되면 HTTP 호출도 바로 끊는다(스레드를 붙잡지 않게). */
    private suspend fun raw(method: String, path: String, body: RequestBody? = null): Pair<Int, String> {
        val req = Request.Builder()
            .url("$base$path")
            .header("Authorization", "Bearer $apiKey")
            .method(method, body)
            .build()
        val call = http.newCall(req)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(AxiomUnavailable("엑시옴 연결 실패: ${e.javaClass.simpleName}", e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use { it.code to it.body?.string().orEmpty() } }
                    result.fold(
                        { if (cont.isActive) cont.resume(it) },
                        { e -> if (cont.isActive) cont.resumeWithException(AxiomUnavailable("엑시옴 응답 읽기 실패", e)) },
                    )
                }
            })
        }
    }

    private inline fun <T> parse(text: String, f: (String) -> T): T =
        try { f(text) } catch (e: Exception) { throw AxiomUnavailable("엑시옴 응답 형식 오류", e) }

    private fun json(s: String) = s.toRequestBody(jsonType)

    override suspend fun health(): AxiomHealth =
        parse(call("GET", "/v1/health")) { EveJson.decodeFromString(AxiomHealth.serializer(), it) }

    override suspend fun submit(job: AxiomJob): String {
        val body = EveJson.encodeToString(AxiomJob.serializer(), job)
        return parse(call("POST", "/v1/jobs", json(body))) { EveJson.decodeFromString(IdBody.serializer(), it).id }
    }

    override suspend fun result(id: String): AxiomResult? {
        val (code, text) = raw("GET", "/v1/jobs/$id")
        if (code == 404) return AxiomResult("gone")
        if (code !in 200..299) fail(code)
        val r = runCatching { EveJson.decodeFromString(AxiomResult.serializer(), text) }.getOrNull() ?: return AxiomResult("failed")
        return when (r.status) {
            "pending", "running" -> null
            "done", "failed" -> r
            else -> AxiomResult("failed")
        }
    }

    override suspend fun query(q: AxiomQuery): JsonElement {
        val body = EveJson.encodeToString(AxiomQuery.serializer(), q)
        return parse(call("POST", "/v1/query", json(body))) { EveJson.decodeFromString(AnswerBody.serializer(), it).answer }
    }

    override suspend fun backup(memoryJson: String) {
        call("PUT", "/v1/backup/memory", json(memoryJson))
    }

    override suspend fun deleteAll() {
        call("DELETE", "/v1/data")
    }
}
