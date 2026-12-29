package eve.core

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    /**
     * 답을 쓰는 대로 받는다. onText에는 지금까지 쓴 글 전체가 온다(조각이 아님). 다른 모델로 넘어가 다시 쓰면
     * 처음부터 새 글이 온다. 아무 스레드에서나 불릴 수 있다. 조각 전송을 못 하면 부르지 않고 완성된 답만 돌려준다.
     */
    suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit): ChatMessage =
        complete(messages, tools)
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

/**
 * AI 서버에 미리 연결해 둔다. 말을 듣기 시작할 때 부르면, 말이 끝난 뒤 새로 연결하느라 기다리지 않는다.
 * 연결만 열려는 것이라 키를 보내지 않고 AI도 부르지 않는다(한도를 안 쓴다). 실패하면 조용히 넘어간다.
 */
fun warmUpConnection(baseUrl: String, http: OkHttpClient = OpenAiChatClient.DEFAULT_HTTP) {
    val url = normalizeBaseUrl(baseUrl).toHttpUrlOrNull()?.resolve("/") ?: return
    http.newCall(Request.Builder().url(url).head().build()).enqueue(object : okhttp3.Callback {
        override fun onFailure(call: okhttp3.Call, e: IOException) = Unit
        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) = response.close()
    })
}

class OpenAiChatClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val effort: ThinkingEffort = ThinkingEffort.AUTO,
    /** 막히면 대신 답할 모델이 있는지. 있으면 오래 기다리지 않는다. */
    private val hasBackup: Boolean = false,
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
        /** 조각 전송을 받지 않는다고 확인된 '주소 모델'. */
        private val streamRejected: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private val REJECT_CODES = setOf(400, 422)
    }

    private val endpoint = normalizeBaseUrl(baseUrl) + "/chat/completions"

    /** '높음'은 답이 늦게 시작되므로 더 기다린다(연결 풀은 공유). */
    private val client: OkHttpClient = when {
        hasBackup -> http.newBuilder().readTimeout(backupWait(effort)).build()
        effort == ThinkingEffort.HIGH -> http.newBuilder().readTimeout(java.time.Duration.ofSeconds(180)).build()
        else -> http
    }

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

    /** 조각 전송을 거절하면(400/422) 한 번에 받는 방식으로 다시 보낸다. */
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit): ChatMessage {
        val key = "$endpoint $model"
        if (key in streamRejected) return complete(messages, tools)
        val wire = effort.wire?.takeUnless { "$key $it" in effortRejected }
        return try {
            send(messages, tools, wire, onText)
        } catch (e: ChatApiException) {
            if (e.code !in REJECT_CODES) throw e
            complete(messages, tools).also {
                // 생각 강도 때문에 거절당한 거라면 조각 전송 탓이 아니다.
                if (wire == null || "$key $wire" !in effortRejected) {
                    streamRejected += key
                    ChatLog.sink("$model: 조각 전송 미지원, 한 번에 받음")
                }
            }
        }
    }

    private suspend fun send(
        messages: List<ChatMessage>, tools: List<ToolSpec>, effortWire: String?, onText: ((String) -> Unit)? = null,
    ): ChatMessage = withContext(Dispatchers.IO) {
        val body = requestBody(ChatRequest(model, messages, tools.ifEmpty { null }, effortWire, if (onText != null) true else null))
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
        val wrote = java.util.concurrent.atomic.AtomicBoolean()
        try {
            awaitCall(client.newCall(request)) { r, alive ->
                if (!r.isSuccessful) throw httpError(r.code, r.body?.string().orEmpty(), r.header("Retry-After")?.trim()?.toLongOrNull())
                val source = r.body!!.source()
                // 조각 전송을 부탁해도 한 번에 보내는 서버가 있다.
                if (onText != null && r.header("Content-Type").orEmpty().startsWith("text/event-stream")) {
                    readStream(source) { wrote.set(true); if (alive()) onText(it) }
                } else {
                    wholeReply(source.readUtf8())
                }
            }
        } catch (e: java.net.SocketTimeoutException) {
            // 한 글자도 못 받았으면 서버가 막힌 것(504)으로 보고 예비 모델에 넘긴다. 쓰다가 끊긴 답은 이미 읽어 줬을 수 있어 넘기지 않는다.
            throw ChatApiException("AI 응답 시간이 너무 오래 걸려요. 잠시 후 다시 시도해 주세요.", e, code = if (wrote.get()) null else 504)
        } catch (e: IOException) {
            throw ChatApiException("네트워크 연결에 실패했어요.", e)
        }
    }
}

/** 대신 답할 모델이 있을 때 첫 글자를 기다리는 시간. 멀쩡한 서버는 보통 몇 초 안에 답을 시작한다. */
internal fun backupWait(effort: ThinkingEffort): java.time.Duration = java.time.Duration.ofSeconds(
    when (effort) { ThinkingEffort.HIGH -> 90; ThinkingEffort.MEDIUM -> 45; else -> 25 },
)

private fun wholeReply(text: String): ChatMessage = try {
    EveJson.decodeFromString(ChatResponse.serializer(), text).choices.firstOrNull()?.message
        ?: throw ChatApiException("AI 응답이 비어 있어요.")
} catch (e: SerializationException) {
    throw ChatApiException("AI 응답을 해석할 수 없어요.", e)
} catch (e: IllegalArgumentException) {
    throw ChatApiException("AI 응답을 해석할 수 없어요.", e)
}

internal fun httpError(code: Int, text: String, retryAfter: Long?): ChatApiException {
    val detail = serverErrorMessage(text)?.let { "\n서버 메시지: $it" }.orEmpty()
    return when (code) {
        401, 403 -> ChatApiException("API 키가 올바르지 않거나 권한이 없어요. ($code)$detail", code = code)
        429 -> ChatApiException("요청 한도를 넘었어요. 잠시 후 다시 시도해 주세요. (429)$detail", code = code, retryAfterSec = quotaRetrySec(text, retryAfter))
        else -> ChatApiException("AI 서버 오류가 발생했어요. ($code)$detail", code = code)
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

/**
 * 코루틴이 취소되면 진행 중인 HTTP 요청도 바로 끊는다(화면 조작 중지 등).
 * read는 응답 본문을 읽는다(OkHttp 스레드). alive는 아직 기다리는 쪽이 있는지.
 */
private suspend fun <T> awaitCall(call: okhttp3.Call, read: (okhttp3.Response, alive: () -> Boolean) -> T): T =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val r = runCatching { response.use { read(it) { cont.isActive } } }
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
