package dev.eve.assistant.wake

import android.content.Context
import android.os.Build
import dev.eve.assistant.voice.SAMPLE_RATE
import dev.eve.assistant.voice.WakeEngine
import dev.eve.assistant.voice.attachEchoCanceler
import dev.eve.assistant.voice.newAudioRecord
import eve.core.voice.SoundRing
import eve.core.voice.VoiceGate
import eve.core.voice.WakeMatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** 호출 순간 최근 1.5초 오디오. 이어 말하기를 받을 수 있으면 녹음기를 닫지 않고 넘긴다. */
internal class Hit(val clip: ShortArray, val mic: WakeMic?, val gate: VoiceGate)

private const val CALM_BATCH = 3
private const val CALM_SLEEP_MS = 200L

/** 마이크를 열고 호출어를 기다린다. */
internal class WakeListener(private val context: Context) {
    /** 호출어가 들리면 [Hit]을, 녹음 실패면 null을 돌려준다. 숨소리 등 말소리가 아닌 소리는 [VoiceGate]가 거른다. */
    suspend fun listen(templates: List<FloatArray>, threshold: Float, onOpen: (WakeMic) -> Unit): Hit? {
        val ring = SoundRing(SAMPLE_RATE * 2)
        val rec = newAudioRecord()
        val aec = attachEchoCanceler(rec)
        val gate = VoiceGate()
        var keep = false
        val mic = WakeMic(rec).also(onOpen)
        try {
            WakeEngine(context, WakeMatcher(templates, threshold)).use { engine ->
                rec.startRecording()
                val chunk = ShortArray(WakeEngine.CHUNK)
                while (kotlin.coroutines.coroutineContext.isActive) {
                    // 조용할 땐 CPU를 재워 두고 0.24초 치를 몰아서 읽는다(녹음 버퍼는 0.5초 이상).
                    // 쉬는 시간이 읽는 양보다 짧아서 밀리지 않는다.
                    val calm = gate.calm
                    if (calm) delay(CALM_SLEEP_MS)
                    var hit = false
                    repeat(if (calm) CALM_BATCH else 1) {
                        if (!readChunk(rec, chunk)) return null
                        ring.add(chunk)
                        val voiced = gate.feed(chunk)
                        // 호출 뒤에 같이 읽힌 소리도 clip에 들어가도록 묶음은 끝까지 읽는다.
                        if (!hit) hit = engine.process(chunk, voiced)
                    }
                    if (hit) {
                        // 녹음 넘겨받기(EXTRA_AUDIO_SOURCE)는 안드로이드 13부터.
                        keep = Build.VERSION.SDK_INT >= 33
                        return Hit(ring.last(SAMPLE_RATE * 3 / 2), if (keep) mic else null, gate)
                    }
                }
            }
        } finally {
            runCatching { aec?.release() }
            if (!keep) mic.release()
        }
        return null
    }
}
