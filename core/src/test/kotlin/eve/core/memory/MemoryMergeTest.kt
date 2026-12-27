package eve.core.memory

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class MemoryMergeTest {
    private fun item(id: String, text: String, pinned: Boolean = false) =
        MemoryItem(id, MemoryTopic.HABITS, text, 1, 1, MemorySource.USER, pinned)

    @Test fun keepsExistingMemoryUntouched() {
        val keep = item("b", "매일 7시에 기상", pinned = true)
        val out = Memories.merge(MemoryBook(listOf(item("a", "매일 7시 기상"), keep)), setOf("a"), keep.text, MemoryTopic.HABITS, 9)
        assertEquals(listOf(keep), out.items)
    }

    @Test fun addsNewSentenceAsAxiom() {
        val out = Memories.merge(MemoryBook(listOf(item("a", "7시 기상"), item("b", "일찍 기상"))), setOf("a", "b"), "매일 7시 기상", MemoryTopic.HABITS, 9)
        assertEquals(listOf("매일 7시 기상" to MemorySource.AXIOM), out.items.map { it.text to it.source })
    }
}
