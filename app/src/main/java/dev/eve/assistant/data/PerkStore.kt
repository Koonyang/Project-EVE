package dev.eve.assistant.data

import android.content.Context
import eve.core.Action
import eve.core.perk.Barcode
import eve.core.perk.BarcodeDesk
import eve.core.perk.Perk
import eve.core.perk.PerkBook
import eve.core.perk.PerkDesk
import eve.core.perk.PerkKind
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 혜택 지갑 파일. 키스토어 키로 암호화한다. 저장하지 못했으면 던져서 "저장했어요"라고 답하지 않게 한다. */
class PerkStore(context: Context, private val settings: SecureSettings, private val onSaved: () -> Unit = {}) {
    private val file = File(context.applicationContext.filesDir, "perks.enc")

    private val _book = MutableStateFlow(if (file.exists()) read(file) else PerkBook())
    /** null이면 파일이 깨져 열 수 없다. 이때는 새로 적지 않는다(예전 것을 덮어쓰지 않게). */
    val book: StateFlow<PerkBook?> = _book.asStateFlow()

    fun run(a: Action.Perks): String = edit { b ->
        PerkDesk.run(b, a, LocalDate.now(), System.currentTimeMillis()) { UUID.randomUUID().toString() }.let { it.book to it.reply }
    }

    /** 읽은 바코드를 [name] 혜택에 붙인다([BarcodeDesk.save]). */
    fun addCode(name: String, kind: PerkKind?, code: Barcode, changing: Boolean, app: String?): Perk = edit { b ->
        BarcodeDesk.save(b, name, kind, code, changing, app, LocalDate.now(), System.currentTimeMillis()) { UUID.randomUUID().toString() }.let { it.book to it.perk }
    }

    /** 읽고 고치기를 한 번에. 새 지갑이 null이면 저장하지 않는다. */
    @Synchronized fun <T> edit(change: (PerkBook) -> Pair<PerkBook?, T>): T {
        val (book, result) = change(_book.value ?: throw IOException("혜택 지갑 파일을 열 수 없음. 설정 > 엑시옴의 백업에서 되돌려야 함"))
        book?.let(::save)
        return result
    }

    /** 백업에서 통째로 바꾸거나 새로 시작할 때. 깨진 파일은 따로 남겨 둔다. */
    @Synchronized fun replace(b: PerkBook) {
        if (_book.value == null) runCatching { file.copyTo(File(file.parentFile, "perks.bad"), overwrite = true) }
        save(b)
    }

    private fun save(b: PerkBook) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.writeText(settings.seal(b.encode()))
            if (read(tmp) != b) throw IOException("쓴 내용이 다름")
            if (!tmp.renameTo(file)) throw IOException("이름을 바꾸지 못함")
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("혜택을 저장하지 못함", e)
        }
        _book.value = b
        onSaved()
    }

    private fun read(f: File): PerkBook? = runCatching { PerkBook.decode(settings.unseal(f.readText())!!) }.getOrNull()
}
