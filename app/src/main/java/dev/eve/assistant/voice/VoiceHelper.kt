package dev.eve.assistant.voice

import android.content.Context
import dev.eve.assistant.ui.ChatController
import dev.eve.assistant.wake.MicShare
import eve.core.voice.Heard
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 마이크 상태. PREPARING 동안 한 말은 인식기가 못 듣는다. */
enum class MicState { OFF, PREPARING, LISTENING }

/**
 * 화면(앱/어시스턴트 세션/핸즈프리)별 음성 입력·출력 묶음.
 * handsFree: 답변을 항상 읽고, 다 읽으면 다시 듣는다. 아무 말 없으면 onIdle.
 */
class VoiceHelper(context: Context, private val controller: ChatController, private val handsFree: Boolean = false) {
    private val input = SpeechInput(context).also { (context.applicationContext as? dev.eve.assistant.EveApp)?.vocabulary?.refresh() }
    private val speaker = Speaker(context, controller.settings)
    private val scope = MainScope()
    private var startJob: Job? = null
    private val _mic = MutableStateFlow(MicState.OFF)
    val mic: StateFlow<MicState> = _mic.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    /** 완성된 답을 읽는 중인지. 다 읽거나 멈추면 false. */
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    /** 핸즈프리에서 말을 못 알아들었거나 아무 말이 없을 때. */
    var onIdle: (() -> Unit)? = null

    private val reader = ReplyReader(speaker, force = handsFree)
    private val replyHook: (String) -> Unit = { text ->
        _speaking.value = true
        reader.finish(text) { _speaking.value = false; if (handsFree) startListening() }
    }
    private val draftHook: (String?) -> Unit = reader::draft

    private val idleHook: () -> Boolean = { !_speaking.value && _mic.value == MicState.OFF }

    fun attach() {
        controller.onReply = replyHook
        controller.onDraft = draftHook
        controller.voiceIdle = idleHook
    }

    fun detach() {
        stopMic()
        speaker.stop()
        _speaking.value = false
        if (controller.onDraft === draftHook) controller.onDraft = null
        if (controller.onReply === replyHook) controller.onReply = null
        if (controller.voiceIdle === idleHook) controller.voiceIdle = null
    }

    fun toggleMic() {
        if (_mic.value != MicState.OFF) stopMic() else startListening()
    }

    private fun stopMic() {
        startJob?.cancel()
        input.stop()
        _mic.value = MicState.OFF
    }

    /** 이름 호출 대기가 마이크를 놓은 뒤에 듣기 시작한다. */
    private fun beginMic(onHeard: (Heard) -> Unit, onFail: (String) -> Unit) {
        startJob?.cancel()
        _mic.value = MicState.PREPARING
        controller.warmUp()
        startJob = scope.launch {
            MicShare.awaitFree()
            input.listen(
                onHeard = { _mic.value = MicState.OFF; onHeard(it) },
                onFail = { _mic.value = MicState.OFF; onFail(it) },
                onReady = { _mic.value = MicState.LISTENING },
            )
        }
    }

    fun startListening() {
        if (_mic.value != MicState.OFF || controller.busy.value) return
        speaker.stop()
        _speaking.value = false
        beginMic(controller::send) { if (handsFree) onIdle?.invoke() else controller.notice(it) }
    }

    /** 질문을 읽고 대답 한 번을 듣는다. 못 들으면 null. */
    fun ask(question: String, onAnswer: (String?) -> Unit) {
        stopMic()
        speaker.speak(question, force = true) { beginMic({ onAnswer(it.text) }, { onAnswer(null) }) }
    }

    fun say(text: String, onDone: (() -> Unit)? = null) = speaker.speak(text, force = true, onDone = onDone)

    fun shutdown() {
        detach()
        scope.cancel()
        speaker.shutdown()
    }
}
