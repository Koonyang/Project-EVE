package eve.core.game

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 브리핑 맨 위에 놓이는 게임 한 덩이. [filled]는 에너지가 찬 정도로, 많이 찬 게임이 먼저 온다. */
data class GameBrief(val name: String, val head: String, val lines: List<String>, val filled: Float = 0f)

internal object GameClock {
    private val TIME = DateTimeFormatter.ofPattern("H:mm")
    private val DATE = DateTimeFormatter.ofPattern("M/d")

    /** "21:30", "내일 1:30", "1/5 9:00". */
    fun say(ms: Long, now: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone); val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (ChronoUnit.DAYS.between(today, t.toLocalDate())) { 0L -> ""; 1L -> "내일 "; -1L -> "어제 "; else -> t.format(DATE) + " " } + t.format(TIME)
    }

    /** 방금 본 값이 아니면 언제 본 값인지. */
    fun seen(at: Long, now: Long, zone: ZoneId): String? = if (now - at > 5 * 60_000L) "${say(at, now, zone)}에 본 값 기준" else null
}
