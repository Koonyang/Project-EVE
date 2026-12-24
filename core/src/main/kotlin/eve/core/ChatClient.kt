package eve.core

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

interface ChatClient {
    suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage
}

class ChatApiException(
    val userMessage: String,
    cause: Throwable? = null,
    /** HTTP 응답 코드(서버가 답한 경우). */
    val code: Int? = null,
    /** 429일 때 몇 초 뒤에 풀리는지. 하루 한도거나 서버가 안 알려주면 null. */
    val retryAfterSec: Long? = null,
) : Exception(userMessage, cause)

fun normalizeBaseUrl(url: String): String = url.trim().trimEnd('/')

/** 추론형 모델의 생각 강도. AUTO면 요청에 넣지 않아 모델 기본값을 따른다. */
enum class ThinkingEffort(val wire: String?, val label: String) {
    AUTO(null, "모델 기본"), LOW("low", "낮음"), MEDIUM("medium", "보통"), HIGH("high", "높음");

    companion object {
        fun of(name: String?): ThinkingEffort = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

class OpenAiChatClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val effort: ThinkingEffort = ThinkingEffort.AUTO,
) : ChatClient {
    companion object {
        /** 공유 클라이언트. 추론형 모델은 응답이 느려 읽기 제한을 넉넉히 둔다. */
        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(java.time.Duration.ofSeconds(15))
            .readTimeout(java.time.Duration.ofSeconds(90))
            .eventListenerFactory { call -> if (call.request().url.encodedPath.endsWith("/chat/completions")) ChatTimingListener() else okhttp3.EventListener.NONE }
            .build()

        /** 생각 강도를 받지 않는다고 확인된 '주소 모델 강도'. 매번 거절당하고 다시 보내지 않게 앱이 떠 있는 동안 기억한다. */
        private val effortRejected: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private val REJECT_CODES = setOf(400, 422)
    }

    private val endpoint = normalizeBaseUrl(baseUrl) + "/chat/completions"

    /** '높음'은 답이 늦게 시작되므로 더 기다린다(연결 풀은 공유). */
    private val client: OkHttpClient =
        if (effort == ThinkingEffort.HIGH) http.newBuilder().readTimeout(java.time.Duration.ofSeconds(180)).build() else http

    /** 생각 강도를 지원하지 않는 모델이면(400/422) 빼고 한 번 다시 보낸다. */
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
        val key = "$endpoint $model ${effort.wire}"
        if (effort.wire == null || key in effortRejected) return send(messages, tools, null)
        return try {
            send(messages, tools, effort.wire)
        } catch (e: ChatApiException) {
            if (e.code !in REJECT_CODES) throw e
            // 다른 이유의 400이면 아래도 실패하므로, 빼고 성공했을 때만 기억한다.
            send(messages, tools, null).also {
                effortRejected += key
                ChatLog.sink("$model: 생각 강도(${effort.wire}) 미지원, 빼고 보냄")
            }
        }
    }

    private suspend fun send(messages: List<ChatMessage>, tools: List<ToolSpec>, effortWire: String?): ChatMessage =
        withContext(Dispatchers.IO) {
            val body = requestBody(ChatRequest(model, messages, tools.ifEmpty { null }, effortWire))
            ChatLog.sink("요청 $model: ${body.length / 1024}KB, 메시지 ${messages.size}개, 도구 ${tools.size}개")
            val request = try {
                Request.Builder()
                    .url(endpoint)
                    .header("Authorization", "Bearer $apiKey")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .build()
            } catch (e: IllegalArgumentException) {
                throw ChatApiException("서버 주소(Base URL)가 올바르지 않아요.", e)
            }
            val (code, text, retryAfter) = try {
                awaitCall(client.newCall(request))
            } catch (e: java.net.SocketTimeoutException) {
                throw ChatApiException("AI 응답 시간이 너무 오래 걸려요. 잠시 후 다시 시도해 주세요.", e)
            } catch (e: IOException) {
                throw ChatApiException("네트워크 연결에 실패했어요.", e)
            }
            val detail = serverErrorMessage(text)?.let { "\n서버 메시지: $it" }.orEmpty()
            when {
                code == 401 || code == 403 -> throw ChatApiException("API 키가 올바르지 않거나 권한이 없어요. ($code)$detail", code = code)
                code == 429 -> throw ChatApiException("요청 한도를 넘었어요. 잠시 후 다시 시도해 주세요. (429)$detail", code = code, retryAfterSec = quotaRetrySec(text, retryAfter))
                code !in 200..299 -> throw ChatApiException("AI 서버 오류가 발생했어요. ($code)$detail", code = code)
            }
            try {
                EveJson.decodeFromString(ChatResponse.serializer(), text).choices.firstOrNull()?.message
                    ?: throw ChatApiException("AI 응답이 비어 있어요.")
            } catch (e: SerializationException) {
                throw ChatApiException("AI 응답을 해석할 수 없어요.", e)
            } catch (e: IllegalArgumentException) {
                throw ChatApiException("AI 응답을 해석할 수 없어요.", e)
            }
        }
}

/**
 * AI 호출 단계별 시간(호출 시작 기준 ms). 어디서 오래 걸리는지 가르기 위한 진단 로그.
 * 연결이 느리면 네트워크, '응답 시작'이 늦으면 서버가 생각하는 시간.
 */
private class ChatTimingListener : okhttp3.EventListener() {
    private var t0 = 0L
    private val marks = StringBuilder()
    private fun mark(name: String) { marks.append(" $name=${System.currentTimeMillis() - t0}") }
    override fun callStart(call: okhttp3.Call) { t0 = System.currentTimeMillis() }
    override fun dnsEnd(call: okhttp3.Call, domainName: String, inetAddressList: List<java.net.InetAddress>) = mark("dns")
    override fun connectEnd(call: okhttp3.Call, inetSocketAddress: java.net.InetSocketAddress, proxy: java.net.Proxy, protocol: okhttp3.Protocol?) = mark("연결")
    override fun connectionAcquired(call: okhttp3.Call, connection: okhttp3.Connection) = mark("연결확보")
    override fun requestBodyEnd(call: okhttp3.Call, byteCount: Long) = mark("전송끝")
    override fun responseHeadersStart(call: okhttp3.Call) = mark("응답시작")
    override fun responseBodyEnd(call: okhttp3.Call, byteCount: Long) = mark("응답끝(${byteCount / 1024}KB)")
    override fun callEnd(call: okhttp3.Call) { ChatLog.sink("HTTP 단계ms:$marks") }
    override fun callFailed(call: okhttp3.Call, ioe: IOException) { ChatLog.sink("HTTP 실패 ${ioe.javaClass.simpleName} 단계ms:$marks 전체=${System.currentTimeMillis() - t0}") }
    override fun canceled(call: okhttp3.Call) { mark("취소") }
}

/** 코루틴이 취소되면 진행 중인 HTTP 요청도 바로 끊는다(화면 조작 중지 등). */
private suspend fun awaitCall(call: okhttp3.Call): Triple<Int, String, Long?> =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val r = try {
                    response.use { Result.success(Triple(it.code, it.body?.string().orEmpty(), it.header("Retry-After")?.trim()?.toLongOrNull())) }
                } catch (e: IOException) {
                    Result.failure(e)
                }
                if (cont.isActive) cont.resumeWith(r)
            }
        })
    }

/** 요청 JSON. 이미지가 붙은 메시지는 content를 [글자, 이미지] 조각 배열로 바꾼다. */
internal fun requestBody(req: ChatRequest): String {
    val obj = EveJson.encodeToJsonElement(ChatRequest.serializer(), req).jsonObject
    if (req.messages.none { it.imageJpegBase64 != null }) return obj.toString()
    val msgs = obj["messages"]!!.jsonArray.mapIndexed { i, m ->
        val img = req.messages[i].imageJpegBase64 ?: return@mapIndexed m
        JsonObject(m.jsonObject + ("content" to buildJsonArray {
            add(buildJsonObject { put("type", "text"); put("text", req.messages[i].content.orEmpty()) })
            add(buildJsonObject {
                put("type", "image_url")
                putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$img") }
            })
        }))
    }
    return JsonObject(obj + ("messages" to JsonArray(msgs))).toString()
}

private val RETRY_DELAY = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)(?:\\.\\d+)?s\"|retry in (\\d+)(?:\\.\\d+)?s", RegexOption.IGNORE_CASE)

/**
 * 한도가 몇 초 뒤에 풀리는지. 헤더가 없으면 본문(Gemini의 retryDelay)에서 찾는다.
 * Gemini는 하루 한도에도 짧은 시간을 적어 주므로, 하루 한도(PerDay)면 믿지 않고 null.
 */
internal fun quotaRetrySec(body: String, header: Long?): Long? {
    if (body.contains("PerDay", ignoreCase = true)) return null
    return header ?: RETRY_DELAY.find(body)?.let { m -> m.groupValues.drop(1).first { it.isNotEmpty() }.toLongOrNull()?.plus(1) }
}

/** OpenAI 형식 {"error":{"message":..}} 또는 그 배열 형식에서 오류 메시지를 꺼낸다. 최대 300자. */
internal fun serverErrorMessage(body: String): String? = try {
    val root = EveJson.parseToJsonElement(body)
    val obj = when (root) {
        is kotlinx.serialization.json.JsonArray -> root.firstOrNull() as? kotlinx.serialization.json.JsonObject
        is kotlinx.serialization.json.JsonObject -> root
        else -> null
    }
    val err = obj?.get("error")
    val msg = when (err) {
        is kotlinx.serialization.json.JsonObject -> (err["message"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        is kotlinx.serialization.json.JsonPrimitive -> err.content
        else -> (obj?.get("message") as? kotlinx.serialization.json.JsonPrimitive)?.content
    }
    msg?.take(300)
} catch (e: Exception) {
    body.trim().takeIf { it.isNotEmpty() && !it.startsWith("<") }?.take(200)
}
