package dev.eve.assistant.assist

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/** 기본 디지털 어시스턴트로 등록되기 위한 서비스. */
class EveInteractionService : VoiceInteractionService()

class EveSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = EveSession(this)
}

/** 어시스턴트 등록 요건용 빈 인식 서비스. 실제 인식은 SpeechInput이 다른 앱의 인식기를 쓴다. */
class EveRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}
