package eve.core.calendar

import kotlinx.serialization.Serializable

/** 캘린더 일정 하나(반복 일정이면 그 회차). begin/end는 epoch ms. 종일 일정은 UTC 자정 기준. */
@Serializable
data class CalEvent(
    val eventId: Long,
    val begin: Long,
    val end: Long,
    val title: String,
    val allDay: Boolean,
    val place: String? = null,
    val rrule: String? = null,
    val description: String? = null,
    val hasAttendees: Boolean = false,
    val calendarId: Long = 0,
    /** 내가 거절한 초대. */
    val declined: Boolean = false,
    /** 캘린더 앱에서 숨겨 둔 캘린더의 일정. */
    val hidden: Boolean = false,
)

/** AI가 수정·삭제 대상으로 넘기는 값: "일정번호@회차시작". */
val CalEvent.ref: String get() = "$eventId@$begin"

fun parseRef(s: String): Pair<Long, Long>? {
    val parts = s.trim().split('@')
    if (parts.size != 2) return null
    val id = parts[0].toLongOrNull() ?: return null
    val begin = parts[1].toLongOrNull() ?: return null
    return id to begin
}
