package dev.eve.assistant.voice

import android.content.Context
import dev.eve.assistant.ui.ChatController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 화면(앱/어시스턴트 세션/핸즈프리)별 음성 입력·출력 묶음.
 * handsFree: 답변을 항상 읽고, 다 읽으면 다시 듣는다. 아무 말 없으면 onIdle.
 */
class VoiceHelper(context: Context, private val controller: ChatController, private val handsFree: Boolean = false) {
    private val input = SpeechInput(context)
    private val speaker = Speaker(context, controller.settings)
    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    /** 핸즈프리에서 말을 못 알아들었거나 아무 말이 없을 때. */
    var onIdle: (() -> Unit)? = null

    private val replyHook: (String) -> Unit = { text ->
        speaker.speak(text, force = handsFree) { if (handsFree) startListening() }
    }

    fun attach() {
        controller.onReply = replyHook
    }

    fun detach() {
        input.stop()
        _listening.value = false
        speaker.stop()
        if (controller.onReply === replyHook) controller.onReply = null
    }

    fun toggleMic() {
        if (_listening.value) {
            input.stop()
            _listening.value = false
        } else {
            startListening()
        }
    }

    fun startListening() {
        if (_listening.value || controller.busy.value) return
        speaker.stop()
        _listening.value = true
        input.listen(
            onText = { _listening.value = false; controller.send(it) },
            onFail = {
                _listening.value = false
                if (handsFree) onIdle?.invoke() else controller.notice(it)
            },
        )
    }

    /** 질문을 읽고 대답 한 번을 듣는다. 못 들으면 null. */
    fun ask(question: String, onAnswer: (String?) -> Unit) {
        input.stop()
        _listening.value = false
        speaker.speak(question, force = true) {
            _listening.value = true
            input.listen(
                onText = { _listening.value = false; onAnswer(it) },
                onFail = { _listening.value = false; onAnswer(null) },
            )
        }
    }

    fun say(text: String, onDone: (() -> Unit)? = null) = speaker.speak(text, force = true, onDone = onDone)

    fun shutdown() {
        detach()
        speaker.shutdown()
    }
}
