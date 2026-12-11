package dev.eve.assistant.voice

import android.content.Context
import dev.eve.assistant.ui.ChatController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 화면(앱/어시스턴트 세션)별 음성 입력·출력 묶음. */
class VoiceHelper(context: Context, private val controller: ChatController) {
    private val input = SpeechInput(context)
    private val speaker = Speaker(context, controller.settings)
    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()
    private val replyHook: (String) -> Unit = { speaker.speak(it) }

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
            return
        }
        speaker.stop()
        _listening.value = true
        input.listen(
            onText = { _listening.value = false; controller.send(it) },
            onFail = { _listening.value = false; controller.notice(it) },
        )
    }

    fun shutdown() {
        detach()
        speaker.shutdown()
    }
}
