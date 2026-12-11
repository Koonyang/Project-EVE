package eve.core.voice

import kotlin.math.sqrt

/** 여러 등록 특징의 평균(길이 1로 정규화). */
fun meanEmbedding(list: List<FloatArray>): FloatArray {
    require(list.isNotEmpty())
    val dim = list[0].size
    val sum = FloatArray(dim)
    for (e in list) {
        val n = sqrt(e.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
        for (i in 0 until dim) sum[i] += e[i] / n
    }
    val n = sqrt(sum.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
    return FloatArray(dim) { sum[it] / n }
}

class SpeakerVerifier(private val enrolled: FloatArray, private val threshold: Float = 0.45f) {
    fun score(embedding: FloatArray): Float = cosine(enrolled, embedding)
    fun verify(embedding: FloatArray): Boolean = score(embedding) >= threshold
}
