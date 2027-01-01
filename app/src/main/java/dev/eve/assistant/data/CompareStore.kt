package dev.eve.assistant.data

import android.content.Context
import eve.core.compare.CompareReport
import eve.core.compare.ReportBook
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 비교 레포트 파일. 암호화는 [sealLong]. */
class CompareStore(context: Context, private val settings: SecureSettings) {
    private val file = File(context.applicationContext.filesDir, "compare.enc")

    private val bad = File(file.parentFile, "compare.bad")

    /** 깨진 파일은 옆에 치워 두고 새로 시작한다. */
    private val _book = MutableStateFlow(if (!file.exists()) ReportBook() else read(file) ?: ReportBook().also { file.renameTo(bad) })
    val book: StateFlow<ReportBook> = _book.asStateFlow()

    private val _lost = MutableStateFlow(bad.exists())
    /** 깨져서 치워 둔 레포트가 있는지. 되돌리거나 새로 시작할 때까지 백업을 멈춘다. */
    val lost: StateFlow<Boolean> = _lost.asStateFlow()

    /** 백업에 담을 것. 깨진 적이 있으면 null. */
    fun backup(): ReportBook? = _book.value.takeUnless { _lost.value }
    /** 백업에서 통째로 바꿀 때. */
    @Synchronized fun replace(b: ReportBook) { save(b); startOver() }
    /** 깨진 파일을 버리고 지금 있는 것으로 이어 간다. */
    @Synchronized fun startOver() {
        bad.delete()
        _lost.value = bad.exists()
    }

    fun get(id: String): CompareReport? = _book.value.reports.find { it.id == id }
    @Synchronized fun add(r: CompareReport) = save(_book.value.add(r))
    @Synchronized fun remove(id: String) = save(_book.value.remove(id))

    private fun save(b: ReportBook) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.writeText(settings.sealLong(b.encode()))
            if (read(tmp) != b) throw IOException("쓴 내용이 다름")
            if (!tmp.renameTo(file)) throw IOException("이름을 바꾸지 못함")
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("비교 레포트를 저장하지 못함", e)
        }
        _book.value = b
    }

    private fun read(f: File): ReportBook? = runCatching { ReportBook.decode(settings.unsealLong(f.readText())) }.getOrNull()
}
