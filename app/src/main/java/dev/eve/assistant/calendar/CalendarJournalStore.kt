package dev.eve.assistant.calendar

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import eve.core.EveJson
import eve.core.calendar.CalChange
import eve.core.calendar.CalendarJournal
import eve.core.calendar.PendingCalOp
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 캘린더 되돌리기 기록·대기 목록. 일정 내용이 들어 있어 키스토어 키로 암호화해 저장한다. 7일 지나면 버린다. */
class CalendarJournalStore(context: Context, private val settings: SecureSettings) {
    private val file = File(context.applicationContext.filesDir, "calendar_journal.enc")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<CalendarJournal> = _state.asStateFlow()

    private fun load(): CalendarJournal {
        val raw = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() ?: return CalendarJournal()
        val json = settings.unseal(raw) ?: return CalendarJournal()
        return runCatching { EveJson.decodeFromString(CalendarJournal.serializer(), json) }.getOrDefault(CalendarJournal())
            .pruned(System.currentTimeMillis())
    }

    /** 변경 기록. 반환된 변경의 at이 되돌리기·알림의 열쇠. */
    @Synchronized fun record(c: CalChange): CalChange = _state.value.record(c).let { (j, saved) -> update { j }; saved }

    @Synchronized fun defer(op: PendingCalOp): PendingCalOp = _state.value.defer(op).let { (j, saved) -> update { j }; saved }

    @Synchronized fun update(f: (CalendarJournal) -> CalendarJournal): CalendarJournal {
        val next = f(_state.value).pruned(System.currentTimeMillis())
        _state.value = next
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(settings.seal(EveJson.encodeToString(CalendarJournal.serializer(), next)))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
        return next
    }
}
