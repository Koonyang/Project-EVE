package dev.eve.assistant.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.media.AudioFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.util.Log
import androidx.annotation.RequiresApi
import android.speech.SpeechRecognizer
import dev.eve.assistant.EveApp
import eve.core.voice.Heard
import eve.core.voice.RecognizerFailures
import eve.core.voice.heardFrom
import eve.core.voice.isRecognizerFault
import eve.core.voice.recognizerOrder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 음성→텍스트. EVE가 기본 어시스턴트면 시스템 기본 인식기가 EVE의 빈 스텁이 되므로,
 * 다른 앱(구글 등)의 인식 서비스를 직접 골라서 쓴다.
 */
class SpeechInput(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var source: ParcelFileDescriptor? = null

    /** 한 마디 듣는다. 인식기가 듣기 시작하기 전에 오류가 나면 다음 인식기로 바로 넘어간다. */
    fun listen(
        onHeard: (Heard) -> Unit,
        onFail: (String) -> Unit,
        onReady: (() -> Unit)? = null,
        language: String = KOREAN,
        /** 주면 [onFail] 대신 오류 번호(SpeechRecognizer.ERROR_*)를 받는다. */
        onError: ((Int) -> Unit)? = null,
    ) {
        stop()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError?.invoke(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                ?: onFail("마이크 권한이 없어요. EVE 앱의 '시작하기'에서 허용해 주세요.")
            return
        }
        listenWith(orderedRecognizers(language), language, onHeard, onReady) { error ->
            onError?.invoke(error) ?: onFail(if (error == NO_RECOGNIZER) "이 폰에서 쓸 수 있는 음성 인식기가 없어요." else message(error))
        }
    }

    private fun listenWith(
        queue: List<ComponentName>, language: String, onHeard: (Heard) -> Unit, onReady: (() -> Unit)?, onError: (Int) -> Unit,
    ) {
        val target = queue.firstOrNull()
        val r = (if (target != null) SpeechRecognizer.createSpeechRecognizer(context, target) else createOnDevice()) ?: run {
            onError(NO_RECOGNIZER)
            return
        }
        Log.i("SpeechInput", "listening with ${target?.packageName ?: "on-device"}")
        recognizer = r
        var ready = false
        r.setRecognitionListener(listener(r, onHeard, { error ->
            if (target != null && isRecognizerFault(error)) failures.mark(target.packageName, language, SystemClock.elapsedRealtime())
            if (!ready && isRecognizerFault(error) && queue.size > 1) {
                stop()
                listenWith(queue.drop(1), language, onHeard, onReady, onError)
            } else {
                onError(error)
            }
        }, { ready = true; onReady?.invoke() }))
        r.startListening(baseIntent(language, onDevice = target == null))
    }

    /**
     * 인식기가 직접 마이크로 한 마디 듣는다. 메인 스레드에서 부를 것. 못 알아들으면 null.
     * [onReady]는 인식기가 실제로 듣기 시작한 순간(그 전에 한 말은 잘린다).
     */
    suspend fun listenOnce(onReady: (() -> Unit)? = null): Heard? = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { stop() }
        listen({ if (cont.isActive) cont.resume(it) }, { if (cont.isActive) cont.resume(null) }, onReady)
    }

    /**
     * 녹음을 넘겨받는 기기 내 인식기(한국어 모델 설치됨)를 쓸 수 있는지. 메인 스레드에서 부를 것.
     * 구글 앱 인식기는 넘긴 녹음([RecognizerIntent.EXTRA_AUDIO_SOURCE])을 무시하고 마이크를 새로 열어
     * 이미 끝난 말을 놓치거나 첫마디를 자르므로, 이게 되면 [recognize]는 이 인식기로 한다.
     * 한국어 모델이 없으면 내려받기를 요청해 둔다.
     */
    suspend fun canRecognizeOnDevice(): Boolean {
        // 넘긴 녹음을 연달아 못 알아들으면 이 기기에선 그 방식이 안 되는 것으로 보고 실시간 인식으로 돌린다.
        if (sourceFailures >= MAX_SOURCE_FAILURES) return false
        if (onDeviceKo == true) return true
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return false
        val ok = withTimeoutOrNull(2_000) { checkOnDevice() } ?: false
        Log.i("SpeechInput", "on-device ko recognizer: $ok")
        onDeviceKo = ok
        return ok
    }

    @RequiresApi(33)
    private suspend fun checkOnDevice(): Boolean = suspendCancellableCoroutine { cont ->
        val r = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
            ?: run { cont.resume(false); return@suspendCancellableCoroutine }
        var destroyed = false
        val finish = { result: Boolean ->
            if (!destroyed) { destroyed = true; r.destroy() }
            if (cont.isActive) cont.resume(result)
        }
        cont.invokeOnCancellation { context.mainExecutor.execute { finish(false) } }
        val intent = baseIntent()
        r.checkRecognitionSupport(intent, context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(s: RecognitionSupport) {
                val ko = { l: List<String> -> l.any { it.startsWith("ko") } }
                val installed = ko(s.installedOnDeviceLanguages)
                if (!installed && ko(s.supportedOnDeviceLanguages) && !ko(s.pendingOnDeviceLanguages)) {
                    runCatching { r.triggerModelDownload(intent) }
                }
                finish(installed)
            }

            override fun onError(error: Int) = finish(false)
        })
    }

    /**
     * 이미 녹음한 16kHz 모노 PCM을 인식한다(안드로이드 13+, 마이크를 다시 열지 않음).
     * 메인 스레드에서 부를 것. 못 알아들으면 null.
     */
    suspend fun recognize(pcm: ShortArray): Heard? {
        val onDevice = canRecognizeOnDevice()
        val heard = recognizeWith(pcm, onDevice)
        if (onDevice) {
            sourceFailures = if (heard == null) sourceFailures + 1 else 0
            if (heard == null) Log.w("SpeechInput", "on-device recognition of passed audio failed ($sourceFailures)")
        }
        return heard
    }

    private suspend fun recognizeWith(pcm: ShortArray, onDevice: Boolean): Heard? = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { stop() }
        val done = { h: Heard? -> if (cont.isActive) cont.resume(h) }
        if (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            done(null); return@suspendCancellableCoroutine
        }
        stop()
        val r = (if (onDevice) runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull() else null)
            ?: create() ?: run { done(null); return@suspendCancellableCoroutine }
        recognizer = r
        r.setRecognitionListener(listener(r, { done(it) }, { done(null) }))
        val (read, write) = ParcelFileDescriptor.createPipe()
        source = read
        thread(isDaemon = true, name = "eve-pcm-pipe") {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    // 앞뒤로 조용한 0.4초를 붙여야 인식기가 첫·끝 음절을 버리지 않는다.
                    val pad = SAMPLE_RATE * 2 / 5
                    val buf = ByteBuffer.allocate((pcm.size + pad * 2) * 2).order(ByteOrder.LITTLE_ENDIAN)
                    buf.asShortBuffer().put(ShortArray(pad)).put(pcm).put(ShortArray(pad))
                    out.write(buf.array())
                }
            }
        }
        r.startListening(
            baseIntent(onDevice = onDevice)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
        )
    }

    /** 아는 이름을 미리 알려 준다(안드로이드 13+). 이 힌트를 안 쓰는 인식기도 있다. */
    private fun baseIntent(language: String = KOREAN, onDevice: Boolean = false) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        .apply {
            val app = context.applicationContext as? EveApp
            if (Build.VERSION.SDK_INT >= 33 && language == KOREAN && app != null) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(app.vocabulary.hints(onDevice)))
            }
        }

    /** [r]이 아직 쓰는 인식기일 때 첫 결과나 오류 하나만 받는다. 멈춘 뒤나 결과 뒤에 늦게 온 건 버린다. */
    private fun listener(
        r: SpeechRecognizer, onHeard: (Heard) -> Unit, onError: (Int) -> Unit, onReady: (() -> Unit)? = null,
    ) = object : RecognitionListener {
            private var finished = false
            private fun finish(block: () -> Unit) {
                if (finished || recognizer !== r) return
                finished = true
                block()
            }

            override fun onResults(results: Bundle?) {
                val heard = heardFrom(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION))
                finish { if (heard == null) onError(SpeechRecognizer.ERROR_NO_MATCH) else onHeard(heard) }
            }

            override fun onError(error: Int) {
                Log.w("SpeechInput", "recognizer error $error")
                finish { onError(error) }
            }
            override fun onReadyForSpeech(params: Bundle?) { if (!finished && recognizer === r) onReady?.invoke() }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun stop() {
        recognizer?.destroy()
        recognizer = null
        runCatching { source?.close() }
        source = null
    }

    private fun create(): SpeechRecognizer? {
        orderedRecognizers(KOREAN).firstOrNull()?.let { return SpeechRecognizer.createSpeechRecognizer(context, it) }
        return createOnDevice()
    }

    private fun createOnDevice(): SpeechRecognizer? {
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            return SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }
        return null
    }

    private fun orderedRecognizers(language: String): List<ComponentName> {
        val services = installedRecognizers(context)
        val chosen = (context.applicationContext as EveApp).settings.recognizerPackage
        return recognizerOrder(services.map { it.packageName }, chosen, failures.of(language), SystemClock.elapsedRealtime())
            .map { pkg -> services.first { it.packageName == pkg } }
    }

    private fun message(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "잘 못 알아들었어요."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "음성 인식 권한이 없어요."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "음성 인식 중 네트워크 오류가 났어요."
        else -> "음성 인식 오류가 났어요. ($error)"
    }

    companion object {
        private const val KOREAN = "ko-KR"
        /** 폰에 인식기가 하나도 없음. SpeechRecognizer 오류 번호와 겹치지 않는 값. */
        private const val NO_RECOGNIZER = -1

        /** 폰에 있는 다른 앱의 음성 인식 서비스. 우리 앱의 빈 스텁은 뺀다. */
        fun installedRecognizers(context: Context): List<ComponentName> = context.packageManager
            .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .filter { it.packageName != context.packageName }

        /** 메인 스레드에서만 쓴다. */
        private val failures = RecognizerFailures()
        /** 기기 내 한국어 인식 가능 여부(확인되면 프로세스 동안 기억). */
        @Volatile private var onDeviceKo: Boolean? = null
        /** 기기 내 인식기에 넘긴 녹음을 연달아 못 알아들은 횟수. */
        @Volatile private var sourceFailures = 0
        private const val MAX_SOURCE_FAILURES = 2
    }
}
