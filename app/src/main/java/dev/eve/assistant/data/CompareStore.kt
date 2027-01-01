package dev.eve.assistant.data

import android.content.Context
import eve.core.compare.CompareReport
import eve.core.compare.ReportBook
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 비교 레포트 파일. 암호화는 [sealLong]. 다시 만들 수 있는 것이라 백업하지 않는다. */
class CompareStore(context: Context, private val settings: SecureSettings) {
    private val file = File(context.applicationContext.filesDir, "compare.enc")

    /** 깨진 파일은 옆에 치워 두고 새로 시작한다. */
    private val _book = MutableStateFlow(if (!file.exists()) ReportBook() else read(file) ?: ReportBook().also { file.renameTo(File(file.parentFile, "compare.bad")) })
    val book: StateFlow<ReportBook> = _book.asStateFlow()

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
