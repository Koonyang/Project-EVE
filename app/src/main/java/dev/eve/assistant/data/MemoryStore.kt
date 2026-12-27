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
    // load()가 쓰므로 _book보다 먼저 초기화해야 한다.
    private val backup = File(app.filesDir, "memory.json.bak")
    private val _book = MutableStateFlow(load())
    val book: StateFlow<MemoryBook> = _book.asStateFlow()

    private fun readBook(f: File): MemoryBook? =
        if (f.exists()) runCatching { Memories.decode(f.readText()) }.getOrNull() else null

    /**
     * 순서: memory.json → (깨졌으면 시각 붙여 보존하고) 직전 백업 → 아직 안 옮긴 예전 목록 → 빈 기억.
     * 이미 옮긴 예전 목록은 다시 가져오지 않는다(지운 기억이 되살아나지 않게).
     */
    private fun load(): MemoryBook {
        readBook(file)?.let { return it }
        if (file.exists()) runCatching { file.renameTo(File(app.filesDir, "memory.json.bad-${System.currentTimeMillis()}")) }
        readBook(backup)?.let { write(it); return it }
        if (oldPrefs.getBoolean("migrated", false)) return MemoryBook()
        val old = oldPrefs.getString("items", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        if (old.isEmpty()) return MemoryBook()
        val migrated = Memories.migrate(old, System.currentTimeMillis())
        write(migrated)
        oldPrefs.edit().putBoolean("migrated", true).apply()
        return migrated
    }

    /** 실패해도(디스크 가득 등) 앱을 죽이지 않는다. 직전 파일은 .bak으로 남긴다. */
    private fun write(b: MemoryBook): Boolean = runCatching {
        val tmp = File(app.filesDir, "memory.json.tmp")
        tmp.writeText(Memories.encode(b))
        if (file.exists()) file.copyTo(backup, overwrite = true)
        if (!tmp.renameTo(file)) { file.delete(); check(tmp.renameTo(file)) }
    }.isSuccess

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
        save(Memories.merge(_book.value, m.removeIds.toSet(), m.text, m.topic, System.currentTimeMillis()))
    }

    fun recall(query: String): List<MemoryItem> = Memories.recall(_book.value, query)

    @Synchronized fun clear() = save(MemoryBook())

    /** 백업에서 통째로 바꾼다. 저장하지 못하면 던진다. */
    @Synchronized fun replace(b: MemoryBook) {
        if (!write(b)) throw java.io.IOException("기억을 저장하지 못함")
        _book.value = b
    }
}
