package dev.eve.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import eve.core.voice.Fbank
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.sqrt

/** CAM++ 화자 모델: fbank [1,T,80] → 192차원(길이 1로 정규화). */
class SpeakerEngine(modelFile: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
    private val inName = session.inputNames.first()

    /** samples: -1..1. 너무 짧으면 null. */
    fun embed(samples: FloatArray): FloatArray? {
        val feats = Fbank.compute(samples)
        if (feats.size < 20) return null
        val data = FloatArray(feats.size * 80)
        feats.forEachIndexed { i, f -> f.copyInto(data, i * 80) }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, feats.size.toLong(), 80)).use { t ->
            session.run(mapOf(inName to t)).use { r ->
                val buf = (r[0] as OnnxTensor).floatBuffer
                val v = FloatArray(buf.remaining()) { buf.get() }
                val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
                return FloatArray(v.size) { v[it] / n }
            }
        }
    }

    override fun close() = session.close()
}
