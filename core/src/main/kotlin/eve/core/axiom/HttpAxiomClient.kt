package eve.core.axiom

import eve.core.EveJson
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.SECONDS)
    .build()

/** 엑시옴 서버 HTTP 구현. 네트워크·서버·형식 문제는 모두 AxiomUnavailable. */
class HttpAxiomClient(baseUrl: String, private val apiKey: String, private val http: OkHttpClient = defaultHttp()) : AxiomClient {
    private val base = baseUrl.trimEnd('/')
    private val jsonType = "application/json".toMediaType()

    @Serializable private data class IdBody(val id: String)
    @Serializable private data class AnswerBody(val answer: JsonElement)

    private suspend fun call(method: String, path: String, body: RequestBody? = null): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$base$path")
            .header("Authorization", "Bearer $apiKey")
            .method(method, body)
            .build()
        try {
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw AxiomUnavailable("엑시옴 응답 ${res.code}")
                res.body?.string().orEmpty()
            }
        } catch (e: AxiomUnavailable) {
            throw e
        } catch (e: java.io.IOException) {
            throw AxiomUnavailable("엑시옴 연결 실패: ${e.javaClass.simpleName}", e)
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
        val r = parse(call("GET", "/v1/jobs/$id")) { EveJson.decodeFromString(AxiomResult.serializer(), it) }
        return if (r.status == "done" || r.status == "failed") r else null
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
