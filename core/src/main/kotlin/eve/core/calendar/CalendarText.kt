package eve.core.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MAX_LINES = 30
private val DAY = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

/** "YYYY-MM-DD" → (그날 0시, 종일), "YYYY-MM-DDTHH:mm" → (그 시각, 시간 일정). 그 밖은 null. */
fun parseWhen(s: String, zone: ZoneId): Pair<Long, Boolean>? {
    val t = s.trim()
    return runCatching {
        if (t.length == 10) LocalDate.parse(t).atStartOfDay(zone).toInstant().toEpochMilli() to true
        else LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() to false
    }.getOrNull()
}

/** 종일 일정 저장값: 그 날짜의 UTC 자정(CalendarContract 규약). */
fun allDayUtcMillis(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** 캘린더에 저장할 값: 종일은 UTC 자정, 시간 일정은 지역 시각. */
fun storeWhen(s: String, zone: ZoneId): Pair<Long, Boolean>? {
    val (local, allDay) = parseWhen(s, zone) ?: return null
    return if (allDay) allDayUtcMillis(LocalDate.parse(s.trim())) to true else local to false
}

/** 끝 값 저장: 날짜만 주면 그날까지(포함) → 다음 날 UTC 자정. 시각이면 지역 시각. */
fun storeEnd(s: String, zone: ZoneId): Long? {
    val (v, allDay) = storeWhen(s, zone) ?: return null
    return if (allDay) allDayUtcMillis(LocalDate.parse(s.trim()).plusDays(1)) else v
}

/**
 * 수정 후 시작·끝. 끝이 없으면: 종일↔시간이 바뀌면 기본 길이(1시간/하루), 같으면 원래 길이 유지.
 */
fun newTimes(e: CalEvent, begin: Long?, allDay: Boolean?, end: Long?): Pair<Long, Long> {
    val b = begin ?: e.begin
    val ad = allDay ?: e.allDay
    val en = end ?: when {
        begin == null -> e.end
        ad != e.allDay -> defaultEnd(b, ad)
        else -> b + (e.end - e.begin)
    }
    return b to en
}

/**
 * 조회 결과에서 요청한 날짜(from~to, 지역 날짜, 포함)에 실제로 걸친 것만.
 * 종일은 UTC 날짜로, 시간 일정은 반열린 구간으로 본다(자정에 끝나는 일정·이웃 날 종일 일정 제외).
 */
fun inWindow(events: List<CalEvent>, from: LocalDate, to: LocalDate, zone: ZoneId): List<CalEvent> {
    val fromMs = from.atStartOfDay(zone).toInstant().toEpochMilli()
    val toMs = to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return events.filter { e ->
        if (e.allDay) {
            val first = Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).toLocalDate()
            val endEx = Instant.ofEpochMilli(e.end).atZone(ZoneOffset.UTC).toLocalDate()
            first <= to && endEx > from
        } else e.begin < toMs && e.end > fromMs
    }
}

/** 끝이 없을 때: 시간 일정은 1시간, 종일은 하루. */
fun defaultEnd(begin: Long, allDay: Boolean): Long = begin + if (allDay) 24L * 3600 * 1000 else 3600L * 1000

/** 시간 일정끼리 겹치는 것(반열린 구간). 종일 일정은 겹침으로 치지 않는다. */
fun overlaps(events: List<CalEvent>, begin: Long, end: Long): List<CalEvent> =
    events.filter { !it.allDay && it.begin < end && begin < it.end }

/** 일정 하나를 사람이 읽는 짧은 문장으로(ref 없이). */
fun describe(e: CalEvent, zone: ZoneId): String {
    val place = e.place?.takeIf { it.isNotBlank() }?.let { " @$it" }.orEmpty()
    return if (e.allDay) {
        val first = Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC)
        val last = Instant.ofEpochMilli(e.end).atZone(ZoneOffset.UTC).minusDays(1)
        val range = if (last.toLocalDate() > first.toLocalDate()) "${first.format(DAY)}~${last.format(DAY)}" else first.format(DAY)
        "$range 종일 ${e.title}$place"
    } else {
        val b = Instant.ofEpochMilli(e.begin).atZone(zone)
        val en = Instant.ofEpochMilli(e.end).atZone(zone)
        "${b.format(DAY)} ${b.format(TIME)}-${en.format(TIME)} ${e.title}$place"
    }
}

fun formatEvents(events: List<CalEvent>, zone: ZoneId): String {
    if (events.isEmpty()) return "일정 없음"
    val lines = events.take(MAX_LINES).map { "[${it.ref}] ${describe(it, zone)}" }
    val rest = events.size - MAX_LINES
    return (lines + if (rest > 0) listOf("외 ${rest}개") else emptyList()).joinToString("\n")
}

fun repeatRule(repeat: String?): String? = when (repeat?.trim()?.lowercase()) {
    null, "", "none" -> null
    "daily" -> "FREQ=DAILY"
    "weekly" -> "FREQ=WEEKLY"
    "monthly" -> "FREQ=MONTHLY"
    "yearly" -> "FREQ=YEARLY"
    else -> throw IllegalArgumentException("repeat은 none|daily|weekly|monthly|yearly")
}

/**
 * 매년 반복인데 시작이 이미 지났으면 다음에 돌아오는 날로 옮긴 시작·끝. AI가 연도 없는 생일에 올해나 작년을 붙일 때가 많다.
 * 2년 넘게 지난 해는 사용자가 직접 말한 것("2020년 결혼기념일")으로 보고 그대로 둔다. 2월 29일은 다음 윤년으로 간다.
 */
fun nextYearly(start: String, end: String?, repeat: String?, today: LocalDate): Pair<String, String?> {
    if (repeat?.trim()?.lowercase() != "yearly") return start to end
    val day = runCatching { LocalDate.parse(start.trim().take(10)) }.getOrNull() ?: return start to end
    if (day >= today || day < today.minusYears(2)) return start to end
    val years = (1L..8L).first { n -> day.plusYears(n).let { it >= today && it.dayOfMonth == day.dayOfMonth } }
    fun move(s: String) = LocalDate.parse(s.trim().take(10)).plusYears(years).toString() + s.trim().drop(10)
    val moved = move(start)
    // 끝에는 맞는 해를 붙였으면 그대로 둔다.
    return moved to end?.let { if (it.trim().take(10) < moved.take(10)) move(it) else it }
}
