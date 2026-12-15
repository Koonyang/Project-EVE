package eve.core.axiom

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class OutboxTest {
    private fun item(i: Int, kind: String, payload: String = "p") = OutboxItem("id$i", kind, i.toLong(), payload)

    @Test fun enqueueDropsOldestUsageLogsFirst() {
        var list = (0 until 300).map { item(it, "usage_log") } + (300 until 500).map { item(it, "backup") }
        list = Outbox.enqueue(list, item(999, "memory_tidy"))
        assertEquals(Outbox.MAX_ITEMS, list.size)
        assertTrue(list.none { it.id == "id0" })
        assertEquals(200, list.count { it.kind == "backup" })
        assertEquals("id999", list.last().id)
    }

    @Test fun enqueueDropsOldestAnythingWhenNoLogs() {
        var list = (0 until 500).map { item(it, "backup") }
        list = Outbox.enqueue(list, item(999, "backup"))
        assertEquals(500, list.size)
        assertTrue(list.none { it.id == "id0" })
    }

    @Test fun enqueueRespectsByteCap() {
        var list = emptyList<OutboxItem>()
        repeat(30) { list = Outbox.enqueue(list, item(it, "usage_log", "x".repeat(100_000))) }
        assertTrue(list.sumOf { it.payload.length } <= Outbox.MAX_BYTES)
        assertEquals("id29", list.last().id)
    }

    @Test fun byteCapCountsUtf8Bytes() {
        var list = emptyList<OutboxItem>()
        repeat(10) { list = Outbox.enqueue(list, item(it, "usage_log", "가".repeat(100_000))) }
        assertTrue(list.sumOf { it.payload.toByteArray(Charsets.UTF_8).size } <= Outbox.MAX_BYTES)
        assertEquals(6, list.size)
    }

    @Test fun decodeCorruptIsEmpty() {
        assertEquals(emptyList(), Outbox.decode("not json"))
        val l = listOf(item(1, "backup"))
        assertEquals(l, Outbox.decode(Outbox.encode(l)))
    }
}

class AxiomSyncStateTest {
    @Test fun roundTripAndCorrupt() {
        val s = AxiomSyncState(mapOf("j1" to AxiomFeature.MEMORY_TIDY), 5, 6)
        assertEquals(s, AxiomSyncState.decode(s.encode()))
        assertEquals(AxiomSyncState(), AxiomSyncState.decode("nope"))
    }
}
