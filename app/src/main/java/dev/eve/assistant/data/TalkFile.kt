package dev.eve.assistant.data

import android.content.Context
import eve.core.memory.TalkStore
import java.io.File

/** 지난 대화 요약 파일. 키스토어 키로 암호화해 앱 내부에만 둔다. */
class TalkFile(context: Context, private val settings: SecureSettings) : TalkStore {
    private val file = File(context.applicationContext.filesDir, "talks.enc")

    override fun read(): String? =
        runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()?.let(settings::unseal)

    override fun write(json: String?) {
        runCatching {
            if (json == null) { file.delete(); return }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(settings.seal(json))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
