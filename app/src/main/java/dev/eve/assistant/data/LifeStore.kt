package dev.eve.assistant.data

import android.content.Context
import android.util.Base64
import eve.core.Action
import eve.core.life.LifeBook
import eve.core.life.LifeDesk
import eve.core.life.LifeEntry
import eve.core.life.LifeLog
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.time.LocalDate
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 생활 기록장 파일. 첫 줄은 키스토어로 잠근 파일 키, 나머지는 그 키로 암호화한 기록이다.
 * 키스토어는 큰 데이터를 느리게 처리해서 키만 맡긴다.
 */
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
            tmp.writeText(seal(b.encode()))
            if (read(tmp) != b) throw IOException("쓴 내용이 다름")
            if (keepOld && file.exists()) file.copyTo(backup, overwrite = true)
            if (!tmp.renameTo(file)) throw IOException("이름을 바꾸지 못함")
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("기록을 저장하지 못함", e)
        }
        _book.value = b
    }

    private fun read(f: File): LifeBook? = runCatching { LifeBook.decode(unseal(f.readText())) }.getOrNull()

    private fun seal(json: String): String {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return settings.seal(b64(key)) + "\n" + b64(iv + cipher(Cipher.ENCRYPT_MODE, key, iv).doFinal(json.toByteArray()))
    }

    private fun unseal(text: String): String {
        val (sealedKey, body) = text.split('\n', limit = 2)
        val key = Base64.decode(settings.unseal(sealedKey)!!, Base64.NO_WRAP)
        val bytes = Base64.decode(body, Base64.NO_WRAP)
        return String(cipher(Cipher.DECRYPT_MODE, key, bytes.copyOf(12)).doFinal(bytes, 12, bytes.size - 12))
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun cipher(mode: Int, key: ByteArray, iv: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
}
