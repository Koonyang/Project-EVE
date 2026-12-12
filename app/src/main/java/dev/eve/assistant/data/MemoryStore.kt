package dev.eve.assistant.data

import android.content.Context
import eve.core.MemoryList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 빌레가 사용자에 대해 기억하는 것. 기기 안에만 저장. */
class MemoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("eve_memory", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<String>> = _items.asStateFlow()

    private fun load(): List<String> =
        prefs.getString("items", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private fun save(list: List<String>) {
        prefs.edit().putString("items", list.joinToString("\n")).apply()
        _items.value = list
    }

    @Synchronized fun add(fact: String) = save(MemoryList.add(_items.value, fact))

    /** 지운 항목을 돌려준다. */
    @Synchronized fun remove(query: String): List<String> {
        val (kept, gone) = MemoryList.remove(_items.value, query)
        if (gone.isNotEmpty()) save(kept)
        return gone
    }

    @Synchronized fun removeAt(index: Int) = save(_items.value.filterIndexed { i, _ -> i != index })

    fun clear() = save(emptyList())
}
