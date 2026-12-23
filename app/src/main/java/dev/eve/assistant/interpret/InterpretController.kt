package dev.eve.assistant.interpret

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.voice.Speaker
import dev.eve.assistant.voice.SpeechInput
import dev.eve.assistant.wake.WakeService
import eve.core.chatClientFor
import eve.core.interpret.InterpretLang
import eve.core.interpret.InterpretState
import eve.core.interpret.Phase
import eve.core.interpret.Side
import eve.core.interpret.recognizerFailure
import eve.core.interpret.translate
import eve.core.interpret.translateFailure
import eve.core.voice.Heard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 통역의 차례 상태를 음성 인식·AI·읽기에 연결한다. 메인 스레드에서만 쓴다.
 * 대화는 메모리에만 있다. 채팅([dev.eve.assistant.ui.ChatController])과 섞지 않고 로그에도 남기지 않는다.
 */
class InterpretController(context: Context, private val settings: SecureSettings, lang: InterpretLang) {
    private val input = SpeechInput(context)
    private val speaker = Speaker(context, settings)
    private val scope = MainScope()
    private var work: Job? = null
    private val _state = MutableStateFlow(InterpretState(lang, speakOn = settings.interpretSpeak))
    val state: StateFlow<InterpretState> = _state.asStateFlow()

    init { settings.interpretLang = lang }

    fun tap(who: Side) = begin(_state.value.tap(who))

    fun edit(text: String) {
        val next = _state.value.edit(text)
        if (next != _state.value) begin(next)
    }

    fun switchTo(lang: InterpretLang) {
        if (lang == _state.value.other) return
        settings.interpretLang = lang
        begin(_state.value.switchTo(lang))
    }

    fun setSpeak(on: Boolean) {
        settings.interpretSpeak = on
        // 읽는 중에 끄면 바로 멈춘다.
        if (!on && _state.value.phase == Phase.SPEAKING) pause()
        _state.value = _state.value.copy(speakOn = on)
    }

    /** 화면이 가려지면 듣기·번역·읽기를 멈춘다. */
    fun pause() {
        if (_state.value.phase != Phase.IDLE) begin(_state.value.tap(_state.value.side))
    }

    fun close() {
        pause()
        input.stop()
        scope.cancel()
        speaker.shutdown()
    }

    /** 하던 일을 모두 멈추고 새 차례를 시작한다. */
    private fun begin(next: InterpretState) {
        work?.cancel()
        input.stop()
        speaker.stop()
        _state.value = next
        when (next.phase) {
            Phase.PREPARING -> listen(next)
            Phase.TRANSLATING -> translateNow(Heard(next.source))
            else -> Unit
        }
    }

    private fun listen(s: InterpretState) {
        work = scope.launch {
            WakeService.awaitMicFree()
            input.listen(
                onHeard = { h ->
                    _state.value = _state.value.heard(s.job, h.text)
                    if (_state.value.let { it.job == s.job && it.phase == Phase.TRANSLATING }) translateNow(h)
                },
                onFail = {},
                onReady = { _state.value = _state.value.ready(s.job) },
                language = s.from.tag,
                onError = { e -> _state.value = _state.value.misheard(s.job, recognizerFailure(e)) },
            )
        }
    }

    private fun translateNow(heard: Heard) {
        val s = _state.value
        work = scope.launch {
            val out = try {
                val client = chatClientFor(settings.baseUrl, settings.apiKey, settings.model, settings.fallbackModel)
                translate(client, heard, s.from, s.to, s.context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.fail(s.job, translateFailure(e))
                return@launch
            }
            _state.value = _state.value.translated(s.job, out)
            if (_state.value.let { it.job == s.job && it.phase == Phase.SPEAKING }) {
                speaker.speakIn(out, s.to) { _state.value = _state.value.spoken(s.job) }
            }
        }
    }
}
