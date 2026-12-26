package eve.core.call

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh

/** 비상 사이렌 소리. 800~2200Hz를 1초마다 오르내리는 "위잉" 한 번. */
object Siren {
    const val SAMPLE_RATE = 44_100
    const val MAX_MS = 2 * 60_000L
    private const val CENTER = 1500.0
    private const val SWING = 700.0

    /** 1초 동안 정확히 1500번 떨려서, 이어 붙여도 이음매에서 튀지 않는다. */
    fun wave(): ShortArray = ShortArray(SAMPLE_RATE) { i ->
        val t = i.toDouble() / SAMPLE_RATE
        // 주파수 CENTER - SWING*cos(2πt)를 적분한 위상. tanh로 눌러 같은 볼륨에서 더 크게 들리게 한다.
        val phase = 2 * PI * CENTER * t - SWING * sin(2 * PI * t)
        (tanh(3 * sin(phase)) / tanh(3.0) * Short.MAX_VALUE).toInt().toShort()
    }
}
