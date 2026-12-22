package eve.core

import kotlin.math.roundToInt

enum class DeviceOp(val wire: String) {
    FLASHLIGHT_ON("flashlight_on"), FLASHLIGHT_OFF("flashlight_off"),
    VOLUME_UP("volume_up"), VOLUME_DOWN("volume_down"), VOLUME_SET("volume_set"), VOLUME_MUTE("volume_mute"),
    DND_ON("dnd_on"), DND_OFF("dnd_off"),
    MEDIA_PLAY("media_play"), MEDIA_PAUSE("media_pause"), MEDIA_NEXT("media_next"), MEDIA_PREVIOUS("media_previous"),
}

enum class VolumeStream { MEDIA, RING }

/** 볼륨 퍼센트 ↔ 기기 단계 변환. */
object Volume {
    fun toIndex(percent: Int, max: Int): Int = (percent.coerceIn(0, 100) * max / 100.0).roundToInt().coerceIn(0, max)
    fun toPercent(index: Int, max: Int): Int = if (max <= 0) 0 else (index.coerceIn(0, max) * 100.0 / max).roundToInt()
    fun step(max: Int): Int = maxOf(1, max / 10)
}
