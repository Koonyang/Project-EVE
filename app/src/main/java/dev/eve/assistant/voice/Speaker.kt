package dev.eve.assistant.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.eve.assistant.data.SecureSettings
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class Speaker(context: Context, private val settings: SecureSettings) : TextToSpeech.OnInitListener {
    private var ready = false
    private var pending: Triple<String, Boolean, (() -> Unit)?>? = null
    private val main = Handler(Looper.getMainLooper())
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()
    private val ids = AtomicInteger()
    private val tts = TextToSpeech(context.applicationContext, this)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            pending?.third?.let { main.post(it) }
            pending = null
            return
        }
        tts.language = Locale.KOREAN
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                utteranceId?.let { callbacks.remove(it) }
            }
        })
        ready = true
        pending?.let { (t, f, cb) -> speak(t, force = f, onDone = cb) }
        pending = null
    }

    private fun finish(id: String?) {
        id?.let { callbacks.remove(it) }?.let { main.post(it) }
    }

    /** force: 설정에서 읽기를 꺼도 말함(핸즈프리). onDone: 말이 끝나면 메인 스레드에서 호출. */
    fun speak(text: String, force: Boolean = false, onDone: (() -> Unit)? = null) {
        if (!force && !settings.ttsEnabled) {
            onDone?.let { main.post(it) }
            return
        }
        if (!ready) {
            pending = Triple(text, force, onDone)
            return
        }
        val id = "eve-${ids.incrementAndGet()}"
        onDone?.let { callbacks[id] = it }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() {
        pending = null
        callbacks.clear()
        if (ready) tts.stop()
    }

    fun shutdown() = tts.shutdown()
}
