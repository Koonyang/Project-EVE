package dev.eve.assistant.calendar

import android.content.Context
import eve.core.Action
import eve.core.ConfirmGate
import eve.core.calendar.ASK_SCOPE_MSG
import eve.core.calendar.CalChange
import eve.core.calendar.CalEvent
import eve.core.calendar.CalScope
import eve.core.calendar.PendingCalOp
import eve.core.calendar.WritePath
import eve.core.calendar.changeSummary
import eve.core.calendar.defaultEnd
import eve.core.calendar.describe
import eve.core.calendar.formatEvents
import eve.core.calendar.inWindow
import eve.core.calendar.newTimes
import eve.core.calendar.nextYearly
import eve.core.calendar.storeEnd
import eve.core.calendar.overlaps
import eve.core.calendar.ref
import eve.core.calendar.repeatRule
import eve.core.calendar.storeWhen
import eve.core.calendar.writePath
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val CALENDAR_PERMISSION_MSG = "캘린더 권한이 필요해요. 빌레 설정 > 캘린더에서 허용해 주세요"

/** 캘린더 도구 실행: 추가는 바로, 수정·삭제는 바로 처리 후 알림(참석자 있으면 확인·대기). */
class CalendarActions(
    private val context: Context,
    private val repo: CalendarRepo,
    private val store: CalendarJournalStore,
    private val gate: ConfirmGate,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(action: Action.Calendar): String = withContext(Dispatchers.IO) {
        when (action) {
            is Action.CalendarList -> if (!repo.hasRead()) CALENDAR_PERMISSION_MSG else list(action)
            is Action.CalendarAdd -> if (!repo.hasWrite()) CALENDAR_PERMISSION_MSG else add(action)
            is Action.CalendarUpdate -> if (!repo.hasWrite() || !repo.hasRead()) CALENDAR_PERMISSION_MSG else update(action)
            is Action.CalendarDelete -> if (!repo.hasWrite() || !repo.hasRead()) CALENDAR_PERMISSION_MSG else delete(action)
        }
    }

    private fun list(a: Action.CalendarList): String {
        val fromDate = runCatching { java.time.LocalDate.parse(a.from) }.getOrNull() ?: return "from 형식 오류"
        val toDate = runCatching { java.time.LocalDate.parse(a.to) }.getOrNull() ?: return "to 형식 오류"
        // 종일 일정은 UTC 자정에 저장돼 있어 앞뒤로 하루씩 넓혀 받은 뒤 날짜로 거른다.
        val from = fromDate.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = toDate.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        return formatEvents(inWindow(repo.list(from, to), fromDate, toDate, zone), zone)
    }

    private fun add(a: Action.CalendarAdd): String {
        val today = java.time.Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        val (startText, endText) = nextYearly(a.start, a.end, a.repeat, today)
        val (begin, allDay) = storeWhen(startText, zone) ?: return "start 형식 오류"
        val end = endText?.let { storeEnd(it, zone) ?: return "end 형식 오류" } ?: defaultEnd(begin, allDay)
        if (end <= begin) return "끝이 시작보다 빨라요"
        val clash = if (allDay || !repo.hasRead()) emptyList() else overlaps(repo.list(begin, end), begin, end)
        val id = repo.insert(a.title, begin, end, allDay, a.place, repeatRule(a.repeat))
        val added = CalEvent(id, begin, end, a.title, allDay, a.place)
        val line = describe(added, zone)
        store.record(CalChange.Added(clock(), "추가: $line", id))
        return "추가함: $line" + if (clash.isEmpty()) "" else "\n겹침: " + clash.joinToString(", ") { it.title }
    }

    private suspend fun update(a: Action.CalendarUpdate): String {
        val e = repo.get(a.ref) ?: return NOT_FOUND
        val begin = a.start?.let { storeWhen(it, zone) ?: return "start 형식 오류" }
        val end = a.end?.let { storeEnd(it, zone) ?: return "end 형식 오류" }
        val (newBegin, newEnd) = newTimes(e, begin?.first, begin?.second, end)
        val after = e.copy(
            title = a.title ?: e.title, begin = newBegin, end = newEnd,
            allDay = begin?.second ?: e.allDay, place = a.place ?: e.place,
        )
        if (after.end <= after.begin) return "끝이 시작보다 빨라요"
        val summary = changeSummary(e, after, zone)
        return decideAndRun(e, a.scope, "일정 변경", summary, PendingCalOp(
            UUID.randomUUID().toString(), clock(), "update", e, a.title, a.start, a.end, a.place, a.scope, summary,
        )) { repo.update(e, a.title, begin?.first, end, begin?.second, a.place, a.scope, clock()) }
    }

    private suspend fun delete(a: Action.CalendarDelete): String {
        val e = repo.get(a.ref) ?: return NOT_FOUND
        val summary = changeSummary(e, null, zone)
        return decideAndRun(e, a.scope, "일정 삭제", summary,
            PendingCalOp(UUID.randomUUID().toString(), clock(), "delete", e, scope = a.scope, summary = summary),
        ) { repo.delete(e, a.scope, clock()) }
    }

    private suspend fun decideAndRun(e: CalEvent, scope: CalScope?, title: String, summary: String, pending: PendingCalOp, op: () -> CalChange): String =
        when (writePath(e, scope, gate.uiVisible)) {
            WritePath.ASK_SCOPE -> ASK_SCOPE_MSG
            WritePath.DIRECT -> apply(op, notify = true) + " (알림에서 되돌릴 수 있어)"
            WritePath.CONFIRM ->
                if (withContext(Dispatchers.Main) { gate.ask(title, "$summary\n참석자에게 알림이 갈 수 있어요") }) apply(op, notify = false)
                else "취소했어"
            WritePath.DEFER -> {
                CalendarNotices.showDeferred(context, store.defer(pending))
                "참석자가 있는 일정이라 화면 켜면 확인할게"
            }
        }

    private fun apply(op: () -> CalChange, notify: Boolean): String {
        val change = store.record(op())
        if (notify) CalendarNotices.showUndo(context, change)
        return change.summary
    }

    /** 대기 중인 참석자 일정 변경을 사용자가 [처리]했을 때. 실패하면 대기 목록에 남겨 다시 할 수 있게 한다. */
    @Synchronized fun applyPending(op: PendingCalOp): String {
        if (store.state.value.pending.none { it.id == op.id }) return "이미 처리했어요"
        if (!repo.hasWrite() || !repo.hasRead()) return CALENDAR_PERMISSION_MSG
        return runCatching {
            val e = repo.get(op.target.ref)
            if (e == null) {
                dropPending(op)
                return "그 일정이 이미 없어졌어요"
            }
            val change = if (op.action == "delete") repo.delete(e, op.scope, clock()) else {
                val begin = op.start?.let { storeWhen(it, zone) }
                repo.update(e, op.title, begin?.first, op.end?.let { storeEnd(it, zone) }, begin?.second, op.place, op.scope, clock())
            }
            dropPending(op)
            store.record(change).summary
        }.getOrElse { it.message ?: "처리하지 못했어요" }
    }

    /** 대기 항목과 그 알림을 없앤다. */
    fun dropPending(op: PendingCalOp) {
        store.update { it.copy(pending = it.pending.filterNot { p -> p.id == op.id }) }
        CalendarNotices.cancel(context, op.at)
    }

    /** at으로 찾은 변경을 되돌리고 기록·알림에서 뺀다. */
    @Synchronized fun undo(at: Long): Boolean {
        val c = store.state.value.changes.firstOrNull { it.at == at } ?: return false
        val ok = repo.hasWrite() && repo.hasRead() && repo.undo(c)
        if (ok) {
            store.update { it.copy(changes = it.changes.filterNot { x -> x.at == at }) }
            CalendarNotices.cancel(context, at)
        }
        return ok
    }

    private companion object {
        const val NOT_FOUND = "그 일정을 못 찾았어. calendar_list로 다시 확인해"
    }
}
