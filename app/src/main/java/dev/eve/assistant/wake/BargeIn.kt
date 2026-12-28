package dev.eve.assistant.wake

import android.content.Context
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.SAMPLE_RATE
import dev.eve.assistant.voice.WakeEngine
import eve.core.voice.SoundRing
import eve.core.voice.VoiceGate
import eve.core.voice.WakeMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 빌레가 말하는 동안 이름을 부르는지 듣는다. 대화가 끝나면 [close]한다. */
internal class BargeIn(private val context: Context, private val threshold: Float) : AutoCloseable {
    private var engine: WakeEngine? = null

    /**
     * 이름이 들리면 그때까지의 1.5초 소리, 마이크가 닫히면 null. 같은 [mic]을 다른 곳에서 함께 읽지 말 것.
     * 듣는 동안만 에코 캔슬러를 켜서 우리 목소리를 줄인다(명령을 받을 땐 음질이 떨어져서 끈다).
     */
    suspend fun listen(mic: LiveMic): ShortArray? = withContext(Dispatchers.Default) {
        val templates = Enrollment.loadWake(context)
        if (templates.isEmpty()) return@withContext null
        val e = engine ?: WakeEngine(context, WakeMatcher(templates, threshold)).also { engine = it }
        e.reset()
        val ring = SoundRing(SAMPLE_RATE * 2)
        val gate = VoiceGate()
        val aec = mic.attachEchoCanceler()
        try {
            mic.drain()
            while (true) {
                val chunk = mic.read() ?: return@withContext null
                ring.add(chunk)
                if (e.process(chunk, gate.feed(chunk))) return@withContext ring.last(SAMPLE_RATE * 3 / 2)
            }
            @Suppress("UNREACHABLE_CODE") null
        } finally {
            runCatching { aec?.release() }
        }
    }

    override fun close() { engine?.close(); engine = null }
}
