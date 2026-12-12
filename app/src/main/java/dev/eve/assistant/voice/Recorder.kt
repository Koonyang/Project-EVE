package dev.eve.assistant.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

const val SAMPLE_RATE = 16000

@SuppressLint("MissingPermission")
fun newAudioRecord(): AudioRecord {
    val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val rec = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SAMPLE_RATE),
    )
    // 폰 스피커에서 나오는 소리를 지운다(지원하는 기기만). 녹음기를 닫으면 함께 풀린다.
    if (AcousticEchoCanceler.isAvailable()) {
        runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true }
    }
    return rec
}

/** 고정 길이 녹음 (권한 확인은 호출 측). */
suspend fun recordSeconds(seconds: Double): ShortArray = withContext(Dispatchers.IO) {
    val total = (SAMPLE_RATE * seconds).toInt()
    val out = ShortArray(total)
    val rec = newAudioRecord()
    try {
        rec.startRecording()
        var n = 0
        while (n < total && coroutineContext.isActive) {
            val r = rec.read(out, n, minOf(1600, total - n))
            if (r <= 0) break
            n += r
        }
    } finally {
        rec.stop()
        rec.release()
    }
    out
}

fun ShortArray.toUnitFloats(): FloatArray = FloatArray(size) { this[it] / 32768f }
