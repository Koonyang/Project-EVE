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

/** 끝이 없을 때: 시간 일정은 1시간, 종일은 하루. */
fun defaultEnd(begin: Long, allDay: Boolean): Long = begin + if (allDay) 24L * 3600 * 1000 else 3600L * 1000

/** 시간 일정끼리 겹치는 것(반열린 구간). 종일 일정은 겹침으로 치지 않는다. */
fun overlaps(events: List<CalEvent>, begin: Long, end: Long): List<CalEvent> =
    events.filter { !it.allDay && it.begin < end && begin < it.end }

/** 일정 하나를 사람이 읽는 짧은 문장으로(ref 없이). */
fun describe(e: CalEvent, zone: ZoneId): String {
    val place = e.place?.takeIf { it.isNotBlank() }?.let { " @$it" }.orEmpty()
    return if (e.allDay) {
        "${Instant.ofEpochMilli(e.begin).atZone(ZoneOffset.UTC).format(DAY)} 종일 ${e.title}$place"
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
