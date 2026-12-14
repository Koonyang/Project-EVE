package dev.eve.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import eve.core.voice.WakeMatcher
import java.nio.FloatBuffer
import kotlin.math.sqrt

/**
 * openWakeWord 특징 모델로 80ms(1280샘플)마다 96차원 특징을 뽑아 [matcher]에 넣는다.
 * melspectrogram: [1, N] (int16 값 그대로) → [1,1,F,32], 값은 x/10+2 로 변환.
 * embedding: [1,76,32,1] → [1,1,1,96].
 */
class WakeEngine(context: Context, private val matcher: WakeMatcher?) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val mel = env.createSession(context.assets.open("melspectrogram.onnx").readBytes(), OrtSession.SessionOptions())
    private val emb = env.createSession(context.assets.open("embedding_model.onnx").readBytes(), OrtSession.SessionOptions())
    private val melIn = mel.inputNames.first()
    private val embIn = emb.inputNames.first()

    private val prev = ShortArray(CONTEXT)
    private val melFrames = ArrayDeque<FloatArray>()

    /** 1280샘플 청크를 처리하고, 호출어가 감지되면 true. [allowed]=false면(말소리 아님) 감지하지 않는다. */
    fun process(chunk: ShortArray, allowed: Boolean = true): Boolean {
        val input = FloatArray(CONTEXT + chunk.size)
        for (i in 0 until CONTEXT) input[i] = prev[i].toFloat()
        for (i in chunk.indices) input[CONTEXT + i] = chunk[i].toFloat()
        chunk.copyInto(prev, 0, chunk.size - CONTEXT, chunk.size)
        for (f in melspec(input)) {
            melFrames.addLast(f)
            if (melFrames.size > WINDOW) melFrames.removeFirst()
        }
        if (melFrames.size < WINDOW || matcher == null) return false
        // 말소리가 아니면 어차피 감지하지 않으니 무거운 임베딩 모델을 돌리지 않는다(배터리).
        if (!allowed) { matcher.skip(); return false }
        return matcher.feed(embed(melFrames.toList()), allowed)
    }

    fun reset() {
        prev.fill(0)
        melFrames.clear()
        matcher?.reset()
    }

    /** 등록용: 녹음 전체에서 창별 특징과 해당 구간 에너지. */
    fun embeddingsOf(audio: ShortArray): Pair<List<FloatArray>, List<Float>> {
        val frames = melspec(FloatArray(audio.size) { audio[it].toFloat() })
        val feats = mutableListOf<FloatArray>()
        val energies = mutableListOf<Float>()
        var end = WINDOW
        while (end <= frames.size) {
            feats += embed(frames.subList(end - WINDOW, end))
            val s = maxOf(0, (end - WINDOW) * HOP)
            val e = minOf(audio.size, end * HOP + 400)
            var sum = 0.0
            for (i in s until e) sum += audio[i].toDouble() * audio[i]
            energies += sqrt(sum / maxOf(1, e - s)).toFloat()
            end += STRIDE
        }
        return feats to energies
    }

    private fun melspec(samples: FloatArray): List<FloatArray> {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(samples), longArrayOf(1, samples.size.toLong())).use { t ->
            mel.run(mapOf(melIn to t)).use { r ->
                val buf = (r[0] as OnnxTensor).floatBuffer
                val n = buf.remaining() / BINS
                return List(n) { FloatArray(BINS) { _ -> buf.get() / 10f + 2f } }
            }
        }
    }

    private fun embed(window: List<FloatArray>): FloatArray {
        val data = FloatArray(WINDOW * BINS)
        window.forEachIndexed { i, f -> f.copyInto(data, i * BINS) }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, WINDOW.toLong(), BINS.toLong(), 1)).use { t ->
            emb.run(mapOf(embIn to t)).use { r ->
                val buf = (r[0] as OnnxTensor).floatBuffer
                return FloatArray(buf.remaining()) { buf.get() }
            }
        }
    }

    override fun close() {
        mel.close()
        emb.close()
    }

    companion object {
        const val CHUNK = 1280
        private const val CONTEXT = 480
        private const val WINDOW = 76
        private const val BINS = 32
        private const val HOP = 160
        private const val STRIDE = 8
    }
}
