package eve.core.doze

import eve.core.EveJson
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.serialization.Serializable

enum class DozeMove { NONE, /** 소리를 줄이기 시작. */ FADE, /** 줄이던 것을 되돌린다. */ BACK, /** 멈추고 끈다. */ STOP }

/** 영상을 보다 잠들었는지. 시각은 모두 잠들지 않는 시계(ms). */
class Doze {
    private var active = 0L
    private var seen: Long? = null
    private var fading: Long? = null

    /** 마지막으로 만지거나 움직인 때. */
    val lastActive: Long get() = active

    /** 만지거나 움직였다. 줄이는 중이었으면 되돌려야 한다. */
    fun touched(now: Long): DozeMove { active = now; return back() }

    /** @param watching 밤에 화면을 켜고 영상을 보는 중인지 */
    fun tick(now: Long, watching: Boolean): DozeMove {
        if (!watching) {
            if (now - (seen ?: now) > GAP_MS) seen = null // 영상이 넘어가는 잠깐은 이어서 센다
            return back()
        }
        if (seen == null) active = now
        seen = now
        val from = fading
        return when {
            from != null -> if (now - from >= FADE_MS) { fading = null; seen = null; DozeMove.STOP } else DozeMove.NONE
            now - active >= IDLE_MS -> { fading = now; DozeMove.FADE }
            else -> DozeMove.NONE
        }
    }

    private fun back() = if (fading != null) { fading = null; DozeMove.BACK } else DozeMove.NONE

    companion object {
        const val IDLE_MIN = 40
        const val IDLE_MS = IDLE_MIN * 60_000L
        const val FADE_MS = 60_000L
        const val FROM_HOUR = 22
        const val TO_HOUR = 7
        private const val GAP_MS = 2 * 60_000L

        fun night(hour: Int) = hour >= FROM_HOUR || hour < TO_HOUR

        /** 줄이기 시작한 뒤 [passed]ms일 때의 볼륨. */
        fun volume(start: Int, passed: Long): Int = (start * (FADE_MS - passed).coerceIn(0, FADE_MS) / FADE_MS).toInt()
    }
}

/** 폰이 움직였는지. 1초 평균의 기울기를 견줘서 알림 진동이나 스피커 떨림은 무시한다. */
class StillMeter {
    private var start = 0L
    private var n = 0
    private val sum = FloatArray(3)
    private var base: FloatArray? = null

    fun add(tMs: Long, x: Float, y: Float, z: Float): Boolean {
        if (n == 0) start = tMs
        sum[0] += x; sum[1] += y; sum[2] += z; n++
        if (tMs - start < WINDOW_MS) return false
        val mean = FloatArray(3) { sum[it] / n }
        sum.fill(0f); n = 0
        val old = base
        if (old == null) { base = mean; return false }
        val moved = (0..2).any { abs(mean[it] - old[it]) > MOVED }
        if (moved) base = mean
        return moved
    }

    private companion object { const val WINDOW_MS = 1_000L; const val MOVED = 0.5f }
}

/** 보던 것. 위치는 ms, 모르면 null. */
@Serializable
data class Watched(val app: String, val title: String? = null, val position: Long? = null)

/** 잠들어서 끈 기록 한 건. */
@Serializable
data class DozeRecord(val at: Long, val lastTouch: Long, val stopped: Watched, /** 마지막으로 만졌을 때 보던 것. */ val awake: Watched? = null) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        fun decode(s: String?): DozeRecord? = s?.let { runCatching { EveJson.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

object DozeText {
    const val NONE = "잠들어서 끈 기록이 없어요."
    private val WHEN = DateTimeFormatter.ofPattern("M/d H:mm")
    private val HM = DateTimeFormatter.ofPattern("H:mm")

    fun clock(ms: Long): String = (ms / 1000).let { s ->
        if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun place(w: Watched) = listOfNotNull(w.title?.let { "'$it'" } ?: w.app, w.position?.let(::clock)).joinToString(" ")

    fun answer(r: DozeRecord?, zone: ZoneId): String {
        if (r == null) return NONE
        fun t(ms: Long, f: DateTimeFormatter) = Instant.ofEpochMilli(ms).atZone(zone).format(f)
        val awake = r.awake?.let { ", 보던 것 ${place(it)}" }.orEmpty()
        return "${t(r.at, WHEN)}에 껐어요. 앱 ${r.stopped.app}, 멈춘 곳 ${place(r.stopped)}.\n마지막으로 만진 때 ${t(r.lastTouch, HM)}$awake. 잠든 건 그 뒤예요." +
            if (r.stopped.title == null) "\n제목과 위치는 알림 접근을 켜야 알 수 있어요." else ""
    }
}
