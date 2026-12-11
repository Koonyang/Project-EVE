package dev.eve.assistant.ui

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.exec.AndroidActionExecutor
import dev.eve.assistant.exec.ConfirmGate
import eve.core.Agent
import eve.core.ChatApiException
import eve.core.ChatMessage
import eve.core.OpenAiChatClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiMessage(val fromUser: Boolean, val text: String, val isError: Boolean = false)

/** 앱 화면과 어시스턴트 세션이 함께 쓰는 대화 상태. 대화는 메모리에만 둔다. */
class ChatController(
    context: Context,
    val settings: SecureSettings,
    val gate: ConfirmGate,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val _messages = MutableStateFlow<List<UiMessage>>(emptyList())
    val messages: StateFlow<List<UiMessage>> = _messages.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _launched = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** 다른 앱 화면을 띄웠을 때 발생. 어시스턴트 세션은 이걸 받고 닫힌다. */
    val launched: SharedFlow<Unit> = _launched.asSharedFlow()

    /** 응답이 나오면 호출 (음성 출력용). */
    var onReply: ((String) -> Unit)? = null

    private val history = mutableListOf<ChatMessage>()
    private val executor = AndroidActionExecutor(appContext, gate) { _launched.tryEmit(Unit) }
    private var job: Job? = null

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || _busy.value) return
        _messages.update { it + UiMessage(true, t) }
        if (!settings.isConfigured) {
            add("설정 화면에서 서버 주소, 모델, API 키를 먼저 입력해 주세요.", error = true)
            return
        }
        _busy.value = true
        job = scope.launch {
            val mark = history.size
            try {
                val agent = Agent(OpenAiChatClient(settings.baseUrl, settings.apiKey, settings.model), executor)
                val out = agent.run(history, t).ifBlank { "완료했어요." }
                add(out)
                onReply?.invoke(out)
            } catch (e: CancellationException) {
                rollback(mark)
                throw e
            } catch (e: ChatApiException) {
                rollback(mark)
                add(e.userMessage, error = true)
            } catch (e: Exception) {
                rollback(mark)
                add("알 수 없는 오류: ${e.javaClass.simpleName}", error = true)
            } finally {
                _busy.value = false
            }
        }
    }

    /** 대화 기록에 남기지 않는 안내/오류 메시지. */
    fun notice(text: String) = add(text, error = true)

    fun reset() {
        job?.cancel()
        gate.answer(false)
        history.clear()
        _messages.value = emptyList()
    }

    private fun rollback(size: Int) {
        while (history.size > size) history.removeAt(history.lastIndex)
    }

    private fun add(text: String, error: Boolean = false) {
        _messages.update { it + UiMessage(false, text, error) }
    }
}
