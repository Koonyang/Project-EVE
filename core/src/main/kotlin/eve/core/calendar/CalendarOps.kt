package eve.core.calendar

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class CalScope { THIS, ALL }

/** 수정·삭제를 어떻게 처리할지. */
enum class WritePath { DIRECT, CONFIRM, DEFER, ASK_SCOPE }

const val ASK_SCOPE_MSG = "반복 일정이야. 이번만인지 전체인지 사용자에게 물어보고 scope를 넣어 다시 호출해."

/**
 * 반복 일정인데 범위를 모르면 되묻기. 참석자가 있으면(구글 동기화로 메일이 나감) 화면이 있을 땐 확인, 없으면 대기.
 * 그 밖은 바로 처리하고 사후 알림·되돌리기.
 */
fun writePath(e: CalEvent, scope: CalScope?, uiVisible: Boolean): WritePath = when {
    e.rrule != null && scope == null -> WritePath.ASK_SCOPE
    e.hasAttendees -> if (uiVisible) WritePath.CONFIRM else WritePath.DEFER
    else -> WritePath.DIRECT
}

/** 되돌리기용 변경 기록. */
@Serializable
sealed interface CalChange {
    val at: Long
    val summary: String

    @Serializable @SerialName("added")
    data class Added(override val at: Long, override val summary: String, val eventId: Long) : CalChange

    @Serializable @SerialName("updated")
    data class Updated(override val at: Long, override val summary: String, val before: CalEvent) : CalChange

    @Serializable @SerialName("deleted")
    data class Deleted(override val at: Long, override val summary: String, val before: CalEvent) : CalChange

    /** 반복 일정의 "이번만" 수정·삭제로 생긴 예외 일정. 되돌리기 = 예외 삭제. */
    @Serializable @SerialName("exception")
    data class ExceptionAdded(override val at: Long, override val summary: String, val exceptionId: Long) : CalChange
}

/** 화면이 없어 미뤄 둔 참석자 일정 수정·삭제. action: "update" | "delete". */
@Serializable
data class PendingCalOp(
    val id: String,
    val at: Long,
    val action: String,
    val target: CalEvent,
    val title: String? = null,
    val start: String? = null,
    val end: String? = null,
    val place: String? = null,
    val scope: CalScope? = null,
    val summary: String,
)

private const val KEEP_MS = 7L * 24 * 3600 * 1000

@Serializable
data class CalendarJournal(val changes: List<CalChange> = emptyList(), val pending: List<PendingCalOp> = emptyList()) {
    /** 변경을 기록한다. at이 이미 쓰였으면 뒤로 밀어 겹치지 않게 한다. 반환된 변경의 at을 쓸 것. */
    fun record(c: CalChange): Pair<CalendarJournal, CalChange> {
        val u = freeAt(c.at)
        val saved = when (c) {
            is CalChange.Added -> c.copy(at = u)
            is CalChange.Updated -> c.copy(at = u)
            is CalChange.Deleted -> c.copy(at = u)
            is CalChange.ExceptionAdded -> c.copy(at = u)
        }
        return copy(changes = changes + saved) to saved
    }

    fun defer(op: PendingCalOp): Pair<CalendarJournal, PendingCalOp> {
        val saved = op.copy(at = freeAt(op.at))
        return copy(pending = pending + saved) to saved
    }

    private fun freeAt(at: Long): Long {
        val used = changes.mapTo(HashSet()) { it.at }.apply { pending.forEach { add(it.at) } }
        return generateSequence(at) { it + 1 }.first { it !in used }
    }

    fun pruned(now: Long) = CalendarJournal(changes.filter { now - it.at <= KEEP_MS }, pending.filter { now - it.at <= KEEP_MS })
}

private val DAY = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)
private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_TIME = DateTimeFormatter.ofPattern("M/d(E) HH:mm", Locale.KOREAN)

/** "12/25(금) 팀 회의 14:00 → 15:00" 같은 한 줄. after == null이면 삭제. */
fun changeSummary(before: CalEvent, after: CalEvent?, zone: ZoneId): String {
    if (after == null) return "삭제: ${describe(before, zone)}"
    val bz = if (before.allDay) ZoneOffset.UTC else zone
    val b = Instant.ofEpochMilli(before.begin).atZone(bz)
    val sb = StringBuilder("${b.format(DAY)} ")
    sb.append(if (after.title != before.title) "${before.title} → ${after.title}" else before.title)
    if (after.begin != before.begin || after.end != before.end || after.allDay != before.allDay) {
        val a = Instant.ofEpochMilli(after.begin).atZone(if (after.allDay) ZoneOffset.UTC else zone)
        when {
            after.allDay -> sb.append(" → ${a.format(DAY)} 종일")
            !before.allDay && a.toLocalDate() == b.toLocalDate() -> sb.append(" ${b.format(TIME)} → ${a.format(TIME)}")
            else -> sb.append(" → ${a.format(DAY_TIME)}")
        }
    }
    if (after.place != before.place) sb.append(" @${after.place.orEmpty()}")
    return sb.toString()
}
