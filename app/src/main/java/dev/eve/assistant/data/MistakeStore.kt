package dev.eve.assistant.data

import android.content.Context
import eve.core.feedback.Mistake
import eve.core.feedback.MistakeBook
import eve.core.feedback.Mistakes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 틀린 답 모음. 폰 안에 암호화해 두고 어디로도 보내지 않는다. */
class MistakeStore(context: Context, settings: SecureSettings) {
    private val file = TalkFile(context, settings, "mistakes.enc")
    private val _book = MutableStateFlow(Mistakes.decode(file.read()))
    val book: StateFlow<MistakeBook> = _book.asStateFlow()

    fun toggle(m: Mistake) = save(Mistakes.toggle(_book.value, m))
    fun addAuto(m: Mistake, fix: String) = save(Mistakes.addAuto(_book.value, m, fix))
    fun remove(id: String) = save(Mistakes.remove(_book.value, id))
    fun clear() = save(MistakeBook())

    private fun save(b: MistakeBook) {
        if (b == _book.value) return
        _book.value = b
        file.write(if (b.items.isEmpty()) null else Mistakes.encode(b))
    }
}
