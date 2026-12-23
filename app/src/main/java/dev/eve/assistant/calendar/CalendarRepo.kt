package dev.eve.assistant.calendar

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import dev.eve.assistant.data.SecureSettings
import eve.core.calendar.CalChange
import eve.core.calendar.CalEvent
import eve.core.calendar.CalScope
import eve.core.calendar.changeSummary
import eve.core.calendar.parseRef
import java.time.ZoneId

/** 기기 캘린더(CalendarContract) 조회·쓰기·되돌리기. 권한 확인은 호출하는 쪽에서. */
class CalendarRepo(context: Context, private val settings: SecureSettings, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val app = context.applicationContext
    private val cr: ContentResolver get() = app.contentResolver

    fun hasRead() = granted(Manifest.permission.READ_CALENDAR)
    fun hasWrite() = granted(Manifest.permission.WRITE_CALENDAR)
    private fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private val instanceCols = arrayOf(
        Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY,
        Instances.EVENT_LOCATION, Instances.RRULE, Instances.DESCRIPTION, Instances.CALENDAR_ID, Instances.OWNER_ACCOUNT,
        Instances.SELF_ATTENDEE_STATUS, Instances.VISIBLE,
    )

    fun list(from: Long, to: Long): List<CalEvent> {
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        val out = mutableListOf<CalEvent>()
        val owners = HashMap<Long, String?>()
        cr.query(uri, instanceCols, null, null, "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += CalEvent(
                    eventId = id, begin = c.getLong(1), end = c.getLong(2), title = c.getString(3).orEmpty(),
                    allDay = c.getInt(4) == 1, place = c.getString(5)?.takeIf { it.isNotBlank() },
                    rrule = c.getString(6)?.takeIf { it.isNotBlank() }, description = c.getString(7),
                    calendarId = c.getLong(8),
                    declined = c.getInt(10) == Attendees.ATTENDEE_STATUS_DECLINED, hidden = !c.isNull(11) && c.getInt(11) == 0,
                )
                owners[id] = c.getString(9)
            }
        }
        val invited = othersInvited(owners)
        return out.map { if (it.eventId in invited) it.copy(hasAttendees = true) else it }
    }

    /** 캘린더 주인 말고 다른 참석자가 있는 일정 번호들. owners: 일정 번호 → 캘린더 주인. 한 번에 묶어 조회한다. */
    private fun othersInvited(owners: Map<Long, String?>): Set<Long> {
        val out = HashSet<Long>()
        owners.keys.chunked(500).forEach { ids ->
            cr.query(
                Attendees.CONTENT_URI, arrayOf(Attendees.EVENT_ID, Attendees.ATTENDEE_EMAIL),
                "${Attendees.EVENT_ID} IN (${ids.joinToString(",")})", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (!c.getString(1).equals(owners[id], ignoreCase = true)) out += id
                }
            }
        }
        return out
    }

    fun get(ref: String): CalEvent? {
        val (id, begin) = parseRef(ref) ?: return null
        return list(begin, begin + 1).firstOrNull { it.eventId == id && it.begin == begin }
    }

    /** 쓸 캘린더: 설정값 → 주 계정 캘린더 → 쓰기 가능한 첫 캘린더. */
    private fun targetCalendar(): Long? {
        val all = writable()
        return all.firstOrNull { it.id == settings.calendarId }?.id
            ?: all.firstOrNull { it.primary }?.id ?: all.firstOrNull()?.id
    }

    private data class Cal(val id: Long, val name: String, val primary: Boolean)

    private fun writable(): List<Cal> {
        val out = mutableListOf<Cal>()
        cr.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.IS_PRIMARY, Calendars.ACCOUNT_NAME),
            "${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${Calendars.VISIBLE} = 1", arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) out += Cal(c.getLong(0), "${c.getString(1).orEmpty()} (${c.getString(3).orEmpty()})", c.getInt(2) == 1)
        }
        return out
    }

    fun writableCalendars(): List<Pair<Long, String>> = writable().map { it.id to it.name }

    /** 새 일정. 반환: 일정 번호. 쓸 캘린더가 없으면 예외. */
    fun insert(
        title: String, begin: Long, end: Long, allDay: Boolean, place: String?, rrule: String?,
        calendarId: Long? = null, description: String? = null,
    ): Long {
        val cal = calendarId ?: targetCalendar() ?: throw IllegalStateException("쓸 수 있는 캘린더가 없어요")
        val v = ContentValues().apply {
            put(Events.CALENDAR_ID, cal)
            put(Events.TITLE, title)
            put(Events.DTSTART, begin)
            put(Events.ALL_DAY, if (allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else zone.id)
            place?.let { put(Events.EVENT_LOCATION, it) }
            description?.let { put(Events.DESCRIPTION, it) }
            if (rrule != null) {
                put(Events.RRULE, rrule)
                put(Events.DURATION, duration(begin, end))
            } else put(Events.DTEND, end)
        }
        val uri = cr.insert(Events.CONTENT_URI, v) ?: throw IllegalStateException("캘린더에 저장하지 못했어요")
        return ContentUris.parseId(uri)
    }

    private fun duration(begin: Long, end: Long) = "P${maxOf(0, (end - begin) / 1000)}S"

    /** 반복 일정 전체의 원래 값(되돌리기용). 반복이 아니면 회차 값 그대로. */
    private fun seriesSnapshot(e: CalEvent): CalEvent {
        if (e.rrule == null) return e
        cr.query(ContentUris.withAppendedId(Events.CONTENT_URI, e.eventId), arrayOf(Events.DTSTART, Events.DURATION), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val start = c.getLong(0)
                return e.copy(begin = start, end = start + parseDurationMs(c.getString(1), e.end - e.begin))
            }
        }
        return e
    }

    private fun parseDurationMs(d: String?, fallback: Long): Long {
        val m = Regex("P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?").matchEntire(d ?: return fallback) ?: return fallback
        val (w, dd, h, mi, s) = m.destructured
        fun n(x: String) = x.toLongOrNull() ?: 0
        return ((n(w) * 7 + n(dd)) * 86400 + n(h) * 3600 + n(mi) * 60 + n(s)) * 1000
    }

    fun update(e: CalEvent, title: String?, begin: Long?, end: Long?, allDay: Boolean?, place: String?, scope: CalScope?, now: Long): CalChange {
        val newAllDay = allDay ?: e.allDay
        val (newBegin, newEnd) = eve.core.calendar.newTimes(e, begin, allDay, end)
        val after = e.copy(title = title ?: e.title, begin = newBegin, end = newEnd, allDay = newAllDay, place = place ?: e.place)
        val summary = changeSummary(e, after, zone)
        if (e.rrule != null && scope == CalScope.THIS) {
            val v = ContentValues().apply {
                put(Events.ORIGINAL_INSTANCE_TIME, e.begin)
                put(Events.TITLE, after.title)
                put(Events.DTSTART, after.begin)
                put(Events.DTEND, after.end)
                put(Events.ALL_DAY, if (after.allDay) 1 else 0)
                put(Events.EVENT_TIMEZONE, if (after.allDay) "UTC" else zone.id)
                after.place?.let { put(Events.EVENT_LOCATION, it) }
            }
            return CalChange.ExceptionAdded(now, summary, insertException(e.eventId, v))
        }
        val before = seriesSnapshot(e)
        val v = ContentValues().apply {
            if (title != null) put(Events.TITLE, title)
            if (place != null) put(Events.EVENT_LOCATION, place)
            if (begin != null || end != null || allDay != null) {
                put(Events.ALL_DAY, if (newAllDay) 1 else 0)
                put(Events.EVENT_TIMEZONE, if (newAllDay) "UTC" else zone.id)
                if (e.rrule != null) {
                    put(Events.DTSTART, before.begin + (newBegin - e.begin))
                    put(Events.DURATION, duration(newBegin, newEnd))
                } else {
                    put(Events.DTSTART, newBegin)
                    put(Events.DTEND, newEnd)
                }
            }
        }
        if (cr.update(ContentUris.withAppendedId(Events.CONTENT_URI, e.eventId), v, null, null) < 1) throw IllegalStateException("일정을 고치지 못했어요")
        return CalChange.Updated(now, summary, before)
    }

    fun delete(e: CalEvent, scope: CalScope?, now: Long): CalChange {
        val summary = changeSummary(e, null, zone)
        if (e.rrule != null && scope == CalScope.THIS) {
            val v = ContentValues().apply {
                put(Events.ORIGINAL_INSTANCE_TIME, e.begin)
                put(Events.STATUS, Events.STATUS_CANCELED)
            }
            return CalChange.ExceptionAdded(now, summary, insertException(e.eventId, v))
        }
        val before = seriesSnapshot(e)
        if (cr.delete(ContentUris.withAppendedId(Events.CONTENT_URI, e.eventId), null, null) < 1) throw IllegalStateException("일정을 지우지 못했어요")
        return CalChange.Deleted(now, summary, before)
    }

    private fun insertException(eventId: Long, v: ContentValues): Long {
        val uri = cr.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, eventId), v)
            ?: throw IllegalStateException("반복 일정의 이번 회차를 바꾸지 못했어요")
        return ContentUris.parseId(uri)
    }

    /** 변경을 되돌린다. 성공하면 true. */
    fun undo(c: CalChange): Boolean = runCatching {
        when (c) {
            is CalChange.Added -> deleteRow(c.eventId)
            is CalChange.ExceptionAdded -> deleteRow(c.exceptionId)
            is CalChange.Deleted -> {
                val b = c.before
                // 알림 설정·참석자·지난 예외 회차는 복원하지 않는다(스냅숏 범위만).
                insert(b.title, b.begin, b.end, b.allDay, b.place, b.rrule, b.calendarId.takeIf { it > 0 }, b.description)
                true
            }
            is CalChange.Updated -> {
                val b = c.before
                if (!alive(b.eventId)) return false
                val v = ContentValues().apply {
                    put(Events.TITLE, b.title)
                    put(Events.EVENT_LOCATION, b.place.orEmpty())
                    put(Events.ALL_DAY, if (b.allDay) 1 else 0)
                    put(Events.EVENT_TIMEZONE, if (b.allDay) "UTC" else zone.id)
                    put(Events.DTSTART, b.begin)
                    if (b.rrule != null) put(Events.DURATION, duration(b.begin, b.end)) else put(Events.DTEND, b.end)
                }
                cr.update(ContentUris.withAppendedId(Events.CONTENT_URI, b.eventId), v, null, null) > 0
            }
        }
    }.getOrDefault(false)

    /** 동기화 캘린더는 지운 일정도 삭제 표시만 된 채 남아 있어 수정이 성공한 것처럼 보인다. */
    private fun alive(id: Long): Boolean =
        cr.query(ContentUris.withAppendedId(Events.CONTENT_URI, id), arrayOf(Events.DELETED), null, null, null)
            ?.use { it.moveToFirst() && it.getInt(0) == 0 } ?: false

    private fun deleteRow(id: Long) = cr.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null) > 0
}
