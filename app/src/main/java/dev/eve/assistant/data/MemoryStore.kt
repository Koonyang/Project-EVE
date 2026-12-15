package dev.eve.assistant.data

import android.content.Context
import eve.core.memory.Memories
import eve.core.memory.MemoryBook
import eve.core.memory.MemoryItem
import eve.core.memory.MemorySource
import eve.core.memory.MemoryTopic
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 빌레가 사용자에 대해 기억하는 것. 앱 내부 memory.json에 주제별로 저장. */
class MemoryStore(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "memory.json")
    private val oldPrefs = app.getSharedPreferences("eve_memory", Context.MODE_PRIVATE)
    private val _book = MutableStateFlow(load())
    val book: StateFlow<MemoryBook> = _book.asStateFlow()

    private fun load(): MemoryBook {
        if (file.exists()) {
            Memories.decode(file.readText())?.let { return it }
            // 깨진 파일은 지우지 않고 남겨 둔다.
            file.renameTo(File(file.parentFile, "memory.json.bad"))
        }
        val old = oldPrefs.getString("items", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        if (old.isEmpty()) return MemoryBook()
        val migrated = Memories.migrate(old, System.currentTimeMillis())
        write(migrated)
        oldPrefs.edit().putBoolean("migrated", true).apply()
        return migrated
    }

    private fun write(b: MemoryBook) {
        val tmp = File(file.parentFile, "memory.json.tmp")
        tmp.writeText(Memories.encode(b))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun save(b: MemoryBook) {
        write(b)
        _book.value = b
    }

    @Synchronized fun add(text: String, topic: MemoryTopic? = null, source: MemorySource = MemorySource.USER) =
        save(Memories.add(_book.value, text, topic, System.currentTimeMillis(), source))

    /** 지운 항목을 돌려준다. */
    @Synchronized fun remove(query: String): List<MemoryItem> {
        val (kept, gone) = Memories.remove(_book.value, query)
        if (gone.isNotEmpty()) save(kept)
        return gone
    }

    @Synchronized fun removeIds(ids: Set<String>) = save(Memories.removeIds(_book.value, ids))

    @Synchronized fun setPinned(id: String, pinned: Boolean) = save(Memories.setPinned(_book.value, id, pinned))

    /** 엑시옴 기억 정리 제안 반영: 겹치는 것들을 지우고 합친 문장을 넣는다. 이미 없는 id는 무시. */
    @Synchronized fun applyMerge(m: eve.core.axiom.SuggestionBody.MemoryMerge) {
        val b = Memories.removeIds(_book.value, m.removeIds.toSet())
        save(Memories.add(b, m.text, m.topic, System.currentTimeMillis(), MemorySource.AXIOM))
    }

    fun recall(query: String): List<MemoryItem> = Memories.recall(_book.value, query)

    @Synchronized fun clear() = save(MemoryBook())
}
