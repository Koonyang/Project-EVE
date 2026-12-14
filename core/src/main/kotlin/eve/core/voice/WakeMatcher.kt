package eve.core.voice

import kotlin.math.sqrt

fun cosine(a: FloatArray, b: FloatArray): Float {
    require(a.size == b.size) { "차원 불일치: ${a.size} vs ${b.size}" }
    var dot = 0.0; var na = 0.0; var nb = 0.0
    for (i in a.indices) {
        dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]
    }
    if (na == 0.0 || nb == 0.0) return 0f
    return (dot / (sqrt(na) * sqrt(nb))).toFloat()
}

/** 등록 녹음 하나에서 에너지가 가장 큰 창의 특징을 템플릿으로. */
fun pickTemplate(windows: List<FloatArray>, energies: List<Float>): FloatArray {
    require(windows.isNotEmpty() && windows.size == energies.size)
    return windows[energies.indices.maxBy { energies[it] }]
}

/** 80ms마다 들어오는 특징을 등록 템플릿과 비교. 연속 [consecutive]회 이상 비슷하면 호출. */
class WakeMatcher(
    private val templates: List<FloatArray>,
    private val threshold: Float = 0.70f,
    private val consecutive: Int = 2,
    private val cooldownFrames: Int = 25,
) {
    private var streak = 0
    private var cooldown = 0

    /** [allowed]가 false면(말소리가 아님) 비슷해도 세지 않는다. */
    fun feed(embedding: FloatArray, allowed: Boolean = true): Boolean {
        if (cooldown > 0) {
            cooldown--
            return false
        }
        val best = templates.maxOfOrNull { cosine(it, embedding) } ?: return false
        streak = if (best >= threshold && allowed) streak + 1 else 0
        if (streak >= consecutive) {
            streak = 0
            cooldown = cooldownFrames
            return true
        }
        return false
    }

    /** 말소리가 아니라 특징을 뽑지 않은 프레임: [feed]에 allowed=false를 준 것과 같다. */
    fun skip() {
        if (cooldown > 0) cooldown-- else streak = 0
    }

    fun reset() {
        streak = 0
        cooldown = 0
    }
}
