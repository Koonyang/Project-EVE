package dev.eve.assistant.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

const val SAMPLE_RATE = 16000

@SuppressLint("MissingPermission")
fun newAudioRecord(): AudioRecord {
    val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    return AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SAMPLE_RATE),
    )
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
