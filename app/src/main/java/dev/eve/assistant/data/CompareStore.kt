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

    private val _book = MutableStateFlow(if (file.exists()) read(file) else ReportBook())
    /** null이면 파일이 깨져 열 수 없다. 이때는 새로 적지 않는다. */
    val book: StateFlow<ReportBook?> = _book.asStateFlow()

    fun get(id: String): CompareReport? = _book.value?.reports?.find { it.id == id }
    @Synchronized fun add(r: CompareReport) = save(opened().add(r))
    @Synchronized fun remove(id: String) = save(opened().remove(id))

    private fun opened() = _book.value ?: throw IOException("비교 레포트 파일을 열 수 없음")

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
