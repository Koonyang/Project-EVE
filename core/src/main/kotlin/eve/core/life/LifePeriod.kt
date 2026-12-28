package eve.core.life

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** 기간(양 끝 포함). */
data class DayRange(val from: LocalDate, val to: LocalDate) {
    operator fun contains(d: LocalDate) = d in from..to
}

/** 견줄 이전 기간. [whole]은 이번 기간이 아직 안 끝났을 때만 있는, 이전 기간 전체. */
data class Before(val range: DayRange, val label: String, val whole: DayRange? = null, val wholeLabel: String = "")

/** 물어본 기간. 날짜 계산은 AI에 맡기지 않는다. 한 주는 월요일부터. */
sealed interface LifePeriod {
    enum class Named(val key: String, val label: String) : LifePeriod {
        TODAY("today", "오늘"), YESTERDAY("yesterday", "어제"), THIS_WEEK("this_week", "이번 주"), LAST_WEEK("last_week", "지난주"),
        THIS_MONTH("this_month", "이번 달"), LAST_MONTH("last_month", "지난달"), THIS_YEAR("this_year", "올해"), ALL("all", "지금까지"),
    }
    data class Range(val from: LocalDate, val to: LocalDate) : LifePeriod

    companion object {
        /** null이면 못 알아들은 것. "2026-11-01~2026-11-30"처럼 직접 정할 수도 있다. */
        fun parse(s: String): LifePeriod? {
            Named.entries.firstOrNull { it.key == s.trim().lowercase() }?.let { return it }
            val days = s.split('~').map { runCatching { LocalDate.parse(it.trim()) }.getOrNull() ?: return null }
            return Range(days.first(), days.last()).takeIf { days.size <= 2 && it.from <= it.to }
        }
    }
}

fun LifePeriod.label(): String = when (this) {
    is LifePeriod.Named -> label
    is LifePeriod.Range -> if (from == to) day(from) else "${day(from)}부터 ${day(to)}까지"
}

private fun day(d: LocalDate) = "${d.year}년 ${d.monthValue}월 ${d.dayOfMonth}일"

fun LifePeriod.range(today: LocalDate): DayRange = when (this) {
    is LifePeriod.Range -> DayRange(from, to)
    LifePeriod.Named.TODAY -> DayRange(today, today)
    LifePeriod.Named.YESTERDAY -> today.minusDays(1).let { DayRange(it, it) }
    LifePeriod.Named.THIS_WEEK -> DayRange(monday(today), today)
    LifePeriod.Named.LAST_WEEK -> monday(today).let { DayRange(it.minusWeeks(1), it.minusDays(1)) }
    LifePeriod.Named.THIS_MONTH -> DayRange(today.withDayOfMonth(1), today)
    LifePeriod.Named.LAST_MONTH -> month(today.minusMonths(1))
    LifePeriod.Named.THIS_YEAR -> DayRange(today.withDayOfYear(1), today)
    LifePeriod.Named.ALL -> DayRange(LocalDate.of(1900, 1, 1), today)
}

/** 끝나지 않은 기간은 이전 기간의 같은 날까지와 견준다. minusMonths가 31일을 짧은 달의 끝날로 맞춰 준다. */
fun LifePeriod.before(today: LocalDate): Before? = when (this) {
    LifePeriod.Named.ALL -> null
    LifePeriod.Named.TODAY -> Before(LifePeriod.Named.YESTERDAY.range(today), "어제")
    LifePeriod.Named.YESTERDAY -> today.minusDays(2).let { Before(DayRange(it, it), "그저께") }
    LifePeriod.Named.THIS_WEEK -> LifePeriod.Named.LAST_WEEK.range(today).let {
        val end = today.minusWeeks(1)
        Before(DayRange(it.from, end), "지난주 ${"월화수목금토일"[end.dayOfWeek.value - 1]}요일까지", it, "지난주 전체")
    }
    LifePeriod.Named.LAST_WEEK -> LifePeriod.Named.LAST_WEEK.range(today).let { Before(DayRange(it.from.minusWeeks(1), it.to.minusWeeks(1)), "그 전주") }
    LifePeriod.Named.THIS_MONTH -> today.minusMonths(1).let { Before(DayRange(it.withDayOfMonth(1), it), "지난달 ${it.dayOfMonth}일까지", month(it), "지난달 전체") }
    LifePeriod.Named.LAST_MONTH -> today.minusMonths(2).let { Before(month(it), "${it.monthValue}월") }
    LifePeriod.Named.THIS_YEAR -> today.minusYears(1).let {
        Before(DayRange(it.withDayOfYear(1), it), "작년 ${it.monthValue}월 ${it.dayOfMonth}일까지", DayRange(it.withDayOfYear(1), it.with(TemporalAdjusters.lastDayOfYear())), "작년 전체")
    }
    is LifePeriod.Range ->
        if (from.dayOfMonth == 1 && to == month(from).to) from.minusMonths(1).let { Before(month(it), "${it.monthValue}월") }
        else (ChronoUnit.DAYS.between(from, to) + 1).let { n -> Before(DayRange(from.minusDays(n), to.minusDays(n)), "그 전 ${n}일") }
}

private fun monday(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
private fun month(d: LocalDate) = DayRange(d.withDayOfMonth(1), d.with(TemporalAdjusters.lastDayOfMonth()))
