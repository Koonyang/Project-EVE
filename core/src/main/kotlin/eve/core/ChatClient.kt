package eve.core

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

interface ChatClient {
    suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage
}

class ChatApiException(val userMessage: String, cause: Throwable? = null) : Exception(userMessage, cause)

fun normalizeBaseUrl(url: String): String = url.trim().trimEnd('/')

class OpenAiChatClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val http: OkHttpClient = DEFAULT_HTTP,
) : ChatClient {
    companion object {
        /** 공유 클라이언트. 추론형 모델은 응답이 느려 읽기 제한을 넉넉히 둔다. */
        val DEFAULT_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(java.time.Duration.ofSeconds(15))
            .readTimeout(java.time.Duration.ofSeconds(90))
            .build()
    }

    private val endpoint = normalizeBaseUrl(baseUrl) + "/chat/completions"

    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage =
        withContext(Dispatchers.IO) {
            val body = EveJson.encodeToString(
                ChatRequest.serializer(),
                ChatRequest(model, messages, tools.ifEmpty { null }),
            )
            val request = try {
                Request.Builder()
                    .url(endpoint)
                    .header("Authorization", "Bearer $apiKey")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .build()
            } catch (e: IllegalArgumentException) {
                throw ChatApiException("서버 주소(Base URL)가 올바르지 않아요.", e)
            }
            val (code, text) = try {
                http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
            } catch (e: java.net.SocketTimeoutException) {
                throw ChatApiException("AI 응답 시간이 너무 오래 걸려요. 잠시 후 다시 시도해 주세요.", e)
            } catch (e: IOException) {
                throw ChatApiException("네트워크 연결에 실패했어요.", e)
            }
            when {
                code == 401 || code == 403 -> throw ChatApiException("API 키가 올바르지 않거나 권한이 없어요. ($code)")
                code == 429 -> throw ChatApiException("요청 한도를 넘었어요. 잠시 후 다시 시도해 주세요. (429)")
                code !in 200..299 -> throw ChatApiException("AI 서버 오류가 발생했어요. ($code)")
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
