package dev.eve.assistant.call

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import eve.core.EveJson
import eve.core.call.FollowUp
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class PendingFollowUp(val id: Int, val item: FollowUp, val createdAt: Long)

/**
 * 통화에서 뽑은 제안만 둔다(받아쓰기 원문은 없음). 키스토어 키로 암호화해 앱 내부에 저장하고 7일 지나면 버린다.
 */
class CallFollowUpStore(context: Context, private val settings: SecureSettings) {
    private val file = File(context.applicationContext.filesDir, "call_followups.enc")
    private val ser = ListSerializer(PendingFollowUp.serializer())
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<PendingFollowUp>> = _items.asStateFlow()

    private fun load(): List<PendingFollowUp> {
        val raw = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() ?: return emptyList()
        val json = settings.unseal(raw) ?: return emptyList()
        val now = System.currentTimeMillis()
        return runCatching { EveJson.decodeFromString(ser, json) }.getOrDefault(emptyList()).filter { now - it.createdAt < TTL_MS }
    }

    private fun save(list: List<PendingFollowUp>) {
        _items.value = list
        runCatching {
            if (list.isEmpty()) { file.delete(); return }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(settings.seal(EveJson.encodeToString(ser, list)))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    @Synchronized fun add(item: FollowUp): PendingFollowUp {
        val now = System.currentTimeMillis()
        val p = PendingFollowUp((now xor item.hashCode().toLong()).toInt() and 0x7fffffff, item, now)
        save(load() + p)
        return p
    }

    @Synchronized fun get(id: Int): PendingFollowUp? = load().firstOrNull { it.id == id }
    @Synchronized fun remove(id: Int) = save(load().filterNot { it.id == id })
    @Synchronized fun clear() = save(emptyList())

    companion object { const val TTL_MS = 7L * 24 * 3600 * 1000 }
}
