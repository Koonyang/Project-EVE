package dev.eve.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import dev.eve.assistant.data.SecureSettings
import eve.core.OpenAiChatClient
import eve.core.interpret.InterpretLang
import eve.core.voice.EdgeTts
import eve.core.voice.cleanForSpeech
import eve.core.voice.splitForSpeech
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * 빌레 목소리. 순서:
 * - 온라인: Edge 뉴럴 음성(무료) → 실패하면 폰 기본 TTS(가장 좋은 한국어 음성)
 * - 오프라인: Supertonic(기기 안 AI 음성, 받아 둔 경우) → 없으면 폰 기본 TTS
 */
class Speaker(context: Context, private val settings: SecureSettings) : TextToSpeech.OnInitListener {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val ids = AtomicInteger()
    private val ttsReady = CompletableDeferred<Boolean>()
    private val tts = TextToSpeech(app, this)
    @Volatile private var player: MediaPlayer? = null
    @Volatile private var track: AudioTrack? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) tts.language = Locale.KOREAN
        ttsReady.complete(status == TextToSpeech.SUCCESS)
    }

    /** force: 설정에서 읽기를 꺼도 말함(핸즈프리). onDone: 말이 끝나면 메인 스레드에서 호출(중간에 멈추면 안 부름). */
    fun speak(text: String, force: Boolean = false, onDone: (() -> Unit)? = null) {
        if (!willSpeak(force)) {
            onDone?.let { main.post(it) }
            return
        }
        stop()
        val clean = cleanForSpeech(text)
        if (clean.isBlank()) {
            onDone?.let { main.post(it) }
            return
        }
        job = scope.launch {
            val spoken = try {
                speakNeural(clean)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "뉴럴 음성 실패, 기본 TTS로", e)
                false
            }
            if (!spoken) speakSystem(clean)
            onDone?.invoke()
        }
    }

    /**
     * 통역용: 그 언어의 목소리로 읽는다(읽기 설정과 무관). 읽을 목소리가 없으면 조용히 끝낸다.
     * onDone은 끝나거나 읽을 수 없을 때 부르고, 중간에 멈추면 안 부른다.
     */
    fun speakIn(text: String, lang: InterpretLang, onDone: () -> Unit) {
        stop()
        job = scope.launch {
            val spoken = try {
                if (lang == InterpretLang.KO) speakNeural(text) else isOnline() && speakEdge(text, lang)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "뉴럴 음성 실패, 기본 TTS로 (${e.javaClass.simpleName})")
                false
            }
            if (!spoken) speakSystem(text, lang)
            onDone()
        }
    }

    fun willSpeak(force: Boolean): Boolean = force || settings.ttsEnabled

    fun post(action: () -> Unit) { main.post(action) }

    /** 이어서 읽기를 시작한다. 읽을 글은 [Reading.add]로 차례로 넣는다. 다른 말을 시작하거나 [stop]하면 끝난다. */
    fun startReading(): Reading {
        stop()
        return Reading().also { r -> job = r.job }
    }

    /** 글이 다 나오기 전에 앞에서부터 읽는다. 메인 스레드에서 쓸 것. */
    inner class Reading internal constructor() {
        private inner class Piece(val text: String, val epoch: Int) {
            val stale get() = epoch != this@Reading.epoch
        }

        private var epoch = 0
        private var onDone: () -> Unit = {}
        private val queue = Channel<Piece>(Channel.UNLIMITED)
        internal val job: Job = scope.launch {
            readAll()
            onDone()
        }
        val active: Boolean get() = job.isActive

        fun add(text: String) { queue.trySend(Piece(text, epoch)) }

        /** 넣었지만 아직 소리 내지 않은 글을 버린다. */
        fun dropPending() { epoch++ }

        /** 더 넣을 글이 없다. 다 읽으면 onDone을 부른다. */
        fun end(onDone: () -> Unit) {
            this.onDone = onDone
            queue.close()
        }

        private suspend fun readAll() = coroutineScope {
            val voice = if (settings.voiceMale) InterpretLang.KO.maleVoice else InterpretLang.KO.femaleVoice
            var edge = true // 한 번 실패하면 이 답 동안은 다시 기다리지 않는다
            // 말하는 동안 다음 조각을 미리 받는다.
            val ready = Channel<Pair<Piece, Deferred<ByteArray?>?>>(1)
            launch {
                for (p in queue) {
                    if (p.stale) continue
                    ready.send(p to if (!edge || !isOnline()) null else async(Dispatchers.IO) {
                        try {
                            EdgeTts.synthesize(OpenAiChatClient.DEFAULT_HTTP, p.text, voice, timeoutMs = 10_000)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Edge TTS 실패", e)
                            null
                        }
                    })
                }
                ready.close()
            }
            for ((p, audio) in ready) {
                if (p.stale) { audio?.cancel(); continue }
                val mp3 = audio?.await()
                if (audio != null && mp3 == null) edge = false
                when {
                    p.stale -> Unit
                    mp3 != null -> playMp3(mp3)
                    audio == null && OfflineVoice.isInstalled(app) -> speakOfflineOrSystem(p.text)
                    else -> speakSystem(p.text)
                }
            }
        }
    }

    private suspend fun speakOfflineOrSystem(text: String) = try {
        speakOffline(text)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "오프라인 음성 실패, 기본 TTS로", e)
        speakSystem(text)
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { player?.stop() }
        runCatching { track?.let { it.pause(); it.flush() } }
        if (ttsReady.isCompleted) tts.stop()
    }

    fun shutdown() {
        stop()
        scope.cancel()
        tts.shutdown()
    }

    private fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** 뉴럴 음성으로 말했으면 true. false면 기본 TTS로 넘긴다. */
    private suspend fun speakNeural(text: String): Boolean {
        if (isOnline()) return speakEdge(text)
        if (OfflineVoice.isInstalled(app)) {
            speakOffline(text)
            return true
        }
        return false
    }

    // ---------- Edge(온라인) ----------

    private suspend fun speakEdge(text: String, lang: InterpretLang = InterpretLang.KO): Boolean = coroutineScope {
        val voice = if (settings.voiceMale) lang.maleVoice else lang.femaleVoice
        val parts = splitForSpeech(text)
        fun fetch(i: Int) = async(Dispatchers.IO) {
            runCatching { EdgeTts.synthesize(OpenAiChatClient.DEFAULT_HTTP, parts[i], voice, timeoutMs = 10_000) }
        }
        var next = fetch(0)
        for (i in parts.indices) {
            val mp3 = next.await().getOrElse { e ->
                Log.w(TAG, "Edge TTS 실패", e)
                if (i == 0) return@coroutineScope false
                speakSystem(parts.drop(i).joinToString(" "), lang) // 중간에 끊기면 나머지는 기본 TTS로
                return@coroutineScope true
            }
            if (i + 1 < parts.size) next = fetch(i + 1) // 말하는 동안 다음 조각 미리 받기
            playMp3(mp3)
        }
        true
    }

    private suspend fun playMp3(bytes: ByteArray) {
        val file = File(app.cacheDir, "tts-${ids.incrementAndGet()}.mp3")
        withContext(Dispatchers.IO) { file.writeBytes(bytes) }
        try {
            suspendCancellableCoroutine { cont ->
                val mp = MediaPlayer()
                player = mp
                fun done() {
                    if (player === mp) player = null
                    runCatching { mp.release() }
                    if (cont.isActive) cont.resume(Unit)
                }
                try {
                    mp.setAudioAttributes(speechAttributes())
                    mp.setDataSource(file.absolutePath)
                    mp.setOnCompletionListener { done() }
                    mp.setOnErrorListener { _, _, _ -> done(); true }
                    mp.prepare()
                    mp.start()
                } catch (e: Exception) {
                    Log.w(TAG, "mp3 재생 실패", e)
                    done()
                }
                cont.invokeOnCancellation {
                    main.post {
                        if (player === mp) player = null
                        runCatching { mp.stop() }
                        runCatching { mp.release() }
                    }
                }
            }
        } finally {
            file.delete()
        }
    }

    // ---------- Supertonic(오프라인) ----------

    private suspend fun speakOffline(text: String) = withContext(Dispatchers.Default) {
        val me = coroutineContext.job
        val rate = OfflineVoice.sampleRate(app)
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(speechAttributes())
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setBufferSizeInBytes(maxOf(minBuf, rate * 4 / 2)) // 0.5초
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        var frames = 0L
        try {
            t.play()
            for (part in splitForSpeech(text, maxLen = 120)) {
                if (!me.isActive) break
                OfflineVoice.generate(app, part, settings.voiceMale) { samples ->
                    if (!me.isActive) return@generate false
                    t.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                    frames += samples.size
                    me.isActive
                }
            }
            // 버퍼에 남은 소리가 다 나올 때까지 기다림
            while (isActive && t.playbackHeadPosition < frames) delay(40)
        } finally {
            track = null
            runCatching { t.stop() }
            t.release()
        }
    }

    // ---------- 폰 기본 TTS ----------

    private suspend fun speakSystem(text: String, lang: InterpretLang = InterpretLang.KO) {
        if (!ttsReady.await()) return
        val voice = bestVoice(lang)
        // 다른 언어를 한국어 음성으로 읽으면 못 알아듣는다. 그럴 바엔 읽지 않는다.
        if (voice == null && lang != InterpretLang.KO) return
        if (voice != null && tts.voice != voice && tts.setVoice(voice) != TextToSpeech.SUCCESS && lang != InterpretLang.KO) return
        suspendCancellableCoroutine { cont ->
            val id = "eve-${ids.incrementAndGet()}"
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == id && cont.isActive) cont.resume(Unit)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == id && cont.isActive) cont.resume(Unit)
                }
            })
            if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS && cont.isActive) {
                cont.resume(Unit)
            }
            cont.invokeOnCancellation { tts.stop() }
        }
    }

    /** 설치된 그 언어 음성 중 품질이 가장 높은 것. 오프라인이면 인터넷 필요한 음성은 뺀다. */
    private fun bestVoice(lang: InterpretLang): Voice? {
        val online = isOnline()
        return runCatching { tts.voices }.getOrNull().orEmpty()
            .filter { it.locale.language == Locale.forLanguageTag(lang.tag).language }
            .filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
            .filter { online || !it.isNetworkConnectionRequired }
            // 같은 언어라도 지역이 맞는 음성 먼저(중국어 zh-TW 등).
            .maxWithOrNull(compareBy<Voice>({ it.locale.country == Locale.forLanguageTag(lang.tag).country }, { it.quality }, { !it.isNetworkConnectionRequired }))
    }

    private fun speechAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    companion object {
        private const val TAG = "EveSpeaker"

        /** 읽는 중에 앱이 죽어 남은 음성 파일을 지운다. 앱을 켤 때 부른다. */
        fun clearLeftovers(context: Context) {
            context.cacheDir.listFiles { f -> f.name.startsWith("tts-") && f.name.endsWith(".mp3") }?.forEach { it.delete() }
        }
    }
}

/** 다 읽을 때까지 기다린다(설정에서 읽기를 꺼도 말함). 취소되면 멈춘다. */
suspend fun Speaker.speakAndWait(text: String) = kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
    cont.invokeOnCancellation { stop() }
    speak(text, force = true) { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
}
