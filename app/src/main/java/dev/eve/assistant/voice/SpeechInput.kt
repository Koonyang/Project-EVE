package dev.eve.assistant.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * 음성→텍스트. EVE가 기본 어시스턴트면 시스템 기본 인식기가 EVE의 빈 스텁이 되므로,
 * 다른 앱(구글 등)의 인식 서비스를 직접 골라서 쓴다.
 */
class SpeechInput(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    fun listen(onText: (String) -> Unit, onFail: (String) -> Unit) {
        stop()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onFail("마이크 권한이 없어요. EVE 앱의 '시작하기'에서 허용해 주세요.")
            return
        }
        val r = create() ?: run {
            onFail("이 폰에서 쓸 수 있는 음성 인식기가 없어요.")
            return
        }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) onFail("잘 못 알아들었어요.") else onText(text)
            }

            override fun onError(error: Int) = onFail(message(error))
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        )
    }

    fun stop() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun create(): SpeechRecognizer? {
        findRecognizer()?.let { return SpeechRecognizer.createSpeechRecognizer(context, it) }
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            return SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }
        return null
    }

    private fun findRecognizer(): ComponentName? {
        val services = context.packageManager
            .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .filter { it.packageName != context.packageName }
        return PREFERRED.firstNotNullOfOrNull { pkg -> services.firstOrNull { it.packageName == pkg } }
            ?: services.firstOrNull()
    }

    private fun message(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "잘 못 알아들었어요."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "음성 인식 권한이 없어요."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "음성 인식 중 네트워크 오류가 났어요."
        else -> "음성 인식 오류가 났어요. ($error)"
    }

    private companion object {
        val PREFERRED = listOf(
            "com.google.android.googlequicksearchbox",
            "com.google.android.as",
            "com.google.android.tts",
            "com.samsung.android.bixby.agent",
        )
    }
}
