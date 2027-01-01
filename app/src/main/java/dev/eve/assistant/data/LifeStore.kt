package dev.eve.assistant.data

import android.content.Context
import eve.core.Action
import eve.core.life.LifeBook
import eve.core.life.LifeDesk
import eve.core.life.LifeEntry
import eve.core.life.LifeLog
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 생활 기록장 파일. 암호화는 [sealLong]. */
class LifeStore(context: Context, private val settings: SecureSettings) {
    private val dir = context.applicationContext.filesDir
    private val file = File(dir, "life_log.enc")
    private val backup = File(dir, "life_log.enc.bak")

    private val _book = MutableStateFlow(load())
    /** null이면 파일이 깨져 열 수 없다. 이때는 새로 적지 않는다(예전 기록을 덮어쓰지 않게). */
    val book: StateFlow<LifeBook?> = _book.asStateFlow()

    private fun load(): LifeBook? {
        if (!file.exists() && !backup.exists()) return LifeBook()
        read(file)?.let { return it }
        keepBroken(file)
        return read(backup)?.also { runCatching { backup.copyTo(file, overwrite = true) } }
    }

    private fun keepBroken(f: File) { if (f.exists()) runCatching { f.copyTo(File(dir, "life_log.bad"), overwrite = true) } }

    private fun opened(): LifeBook = _book.value ?: throw IOException("생활 기록 파일을 열 수 없음. 설정 > 엑시옴의 백업에서 되돌려야 함")

    @Synchronized fun run(a: Action.Life): String {
        val out = LifeDesk.run(opened(), a, LocalDate.now(), System.currentTimeMillis()) { UUID.randomUUID().toString() }
        out.book?.let(::save)
        return out.reply
    }

    /** 읽고 고치기를 한 번에. 새 책이 null이면 저장하지 않는다. */
    @Synchronized fun <T> edit(change: (LifeBook) -> Pair<LifeBook?, T>): T {
        val (book, result) = change(opened())
        book?.let(::save)
        return result
    }

    @Synchronized fun put(e: LifeEntry) = save(LifeLog.put(opened(), e))
    @Synchronized fun remove(id: String) = save(LifeLog.remove(opened(), id))

    /** 백업에서 통째로 바꾸거나 모두 지울 때. 깨진 파일은 따로 남겨 둔다. */
    @Synchronized fun replace(b: LifeBook) {
        if (_book.value == null) keepBroken(file)
        save(b, keepOld = _book.value != null)
        if (b.entries.isEmpty()) backup.delete() // 모두 지웠으면 직전 기록도 남기지 않는다
    }

    private fun save(b: LifeBook, keepOld: Boolean = true) {
        val tmp = File(dir, "life_log.enc.tmp")
        try {
            tmp.writeText(settings.sealLong(b.encode()))
            if (read(tmp) != b) throw IOException("쓴 내용이 다름")
            if (keepOld && file.exists()) file.copyTo(backup, overwrite = true)
            if (!tmp.renameTo(file)) throw IOException("이름을 바꾸지 못함")
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("기록을 저장하지 못함", e)
        }
        _book.value = b
    }

    private fun read(f: File): LifeBook? = runCatching { LifeBook.decode(settings.unsealLong(f.readText())) }.getOrNull()
}
