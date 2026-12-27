package dev.eve.assistant.routine

import android.content.Context
import eve.core.routine.Routine
import eve.core.routine.decodeRoutines
import eve.core.routine.encodeRoutines
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 루틴 목록을 앱 내부 파일 routines.json에 저장. */
class RoutineRepository(context: Context) {
    private val file = File(context.filesDir, "routines.json")
    private val _routines = MutableStateFlow(load())
    val routines: StateFlow<List<Routine>> = _routines.asStateFlow()

    private fun load(): List<Routine> = if (file.exists()) decodeRoutines(file.readText()) else emptyList()

    @Synchronized fun save(r: Routine) {
        val list = _routines.value.toMutableList()
        val i = list.indexOfFirst { it.id == r.id }
        if (i >= 0) list[i] = r else list += r
        write(list)
    }

    @Synchronized fun delete(id: String) = write(_routines.value.filterNot { it.id == id })

    /** 백업에서 통째로 바꾼다. 저장하지 못하면 던진다. */
    @Synchronized fun replaceAll(list: List<Routine>) = write(list)

    private fun write(list: List<Routine>) {
        val tmp = File(file.parentFile, "routines.json.tmp")
        tmp.writeText(encodeRoutines(list))
        if (!tmp.renameTo(file)) { file.writeText(encodeRoutines(list)); tmp.delete() }
        _routines.value = list
    }
}
