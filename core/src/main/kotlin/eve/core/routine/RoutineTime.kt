package eve.core.routine

import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * 루틴을 할지 물어볼 때.
 * @param days 1=일, 2=월, …, 7=토(알람과 같다). 비었으면 매일.
 * @param since 이 시각을 정한 때(epoch ms). 그 전에 지나간 회차로는 묻지 않는다.
 */
@Serializable
data class RoutineTime(val hour: Int, val minute: Int, val days: List<Int> = emptyList(), val since: Long = 0)

object RoutineTimes {
    /** 이만큼 지나도록 폰을 안 켰으면 그 회차는 넘어간다. */
    private const val KEEP_HOURS = 12L
    private const val NAMES = "일월화수목금토"

    /** 지금 물어볼 회차가 있는지. asked는 마지막으로 물어본 때(epoch ms, 없으면 0). */
    fun due(t: RoutineTime, asked: Long, now: ZonedDateTime): Boolean = (0L..1L).any { back ->
        val day = now.toLocalDate().minusDays(back)
        val at = day.atTime(t.hour, t.minute).atZone(now.zone)
        (t.days.isEmpty() || day.dayOfWeek.value % 7 + 1 in t.days) &&
            !at.isAfter(now) && now.isBefore(at.plusHours(KEEP_HOURS)) &&
            at.toInstant().toEpochMilli() > maxOf(asked, t.since)
    }

    /** "평일 23:00". */
    fun label(t: RoutineTime): String {
        val set = t.days.toSortedSet()
        val days = when {
            set.isEmpty() || set.size == 7 -> "매일"
            set == setOf(2, 3, 4, 5, 6) -> "평일"
            set == setOf(1, 7) -> "주말"
            else -> (set.filter { it != 1 } + set.filter { it == 1 }).joinToString("·") { NAMES[it - 1].toString() }
        }
        return "$days ${String.format(Locale.ROOT, "%02d:%02d", t.hour, t.minute)}"
    }

    fun set(r: Routine): String =
        r.time?.let { "정함: ${label(it)}이 지나고 처음 잠금을 풀 때 '${r.name}'을 할지 물어봄" } ?: "껐음: '${r.name}'은 이제 정해진 시각에 묻지 않음"

    private const val HOUR = "(\\d{1,2}|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|열한|열두)시"
    private val ABOUT_TIME = Regex("매일|날마다|매주|평일|주말|요일|마다|자동으로|$HOUR(반|\\d{1,2}분)?에|묻지마|물어보지마|하지마")

    /** 부르는 말을 뺀 나머지가 지금 하라는 게 아니라 언제 할지를 정하는 말인지. 공백·기호를 뺀 글로 본다. */
    internal fun setsTime(cleanRest: String): Boolean = ABOUT_TIME.containsMatchIn(cleanRest)
}
