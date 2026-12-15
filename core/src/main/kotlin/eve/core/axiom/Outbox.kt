package eve.core.axiom

import eve.core.EveJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** 엑시옴에 보낼 일. 폰에 쌓아 뒀다가 와이파이+충전 중에 보낸다. */
@Serializable
data class OutboxItem(val id: String, val kind: String, val createdAt: Long, val payload: String)

object Outbox {
    const val MAX_ITEMS = 500
    const val MAX_BYTES = 2_000_000
    private val ser = ListSerializer(OutboxItem.serializer())

    /** 넘치면 오래된 사용 로그부터, 없으면 가장 오래된 것부터 버린다. */
    fun enqueue(list: List<OutboxItem>, item: OutboxItem): List<OutboxItem> {
        val out = (list + item).toMutableList()
        fun over() = out.size > MAX_ITEMS || out.sumOf { it.payload.toByteArray(Charsets.UTF_8).size } > MAX_BYTES
        while (over() && out.size > 1) {
            val i = out.indexOfFirst { it.kind == "usage_log" && it !== item }.takeIf { it >= 0 } ?: 0
            out.removeAt(i)
        }
        return out
    }

    fun encode(list: List<OutboxItem>): String = EveJson.encodeToString(ser, list)

    fun decode(json: String): List<OutboxItem> = runCatching { EveJson.decodeFromString(ser, json) }.getOrDefault(emptyList())
}

/** 백그라운드 동기화 상태. pendingJobs: 엑시옴 작업 id → 기능. */
@Serializable
data class AxiomSyncState(
    val pendingJobs: Map<String, AxiomFeature> = emptyMap(),
    val lastSyncAt: Long? = null,
    val lastBackupAt: Long? = null,
) {
    fun encode(): String = EveJson.encodeToString(serializer(), this)

    companion object {
        fun decode(json: String): AxiomSyncState = runCatching { EveJson.decodeFromString(serializer(), json) }.getOrDefault(AxiomSyncState())
    }
}
