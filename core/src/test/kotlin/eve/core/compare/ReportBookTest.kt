package eve.core.compare

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ReportBookTest {
    private fun report(id: String, conclusion: String = "") = CompareReport(
        id, 1, true, listOf("통화"), Side("A", prices = listOf(SitePrice(1000, 1))), Side("B"),
        listOf(Source(1, "가게", "https://a.kr")), conclusion, false, listOf(Section("가격", "글", listOf(1))),
    )

    @Test fun keepsTheNewestFifty() {
        val b = (1..51).fold(ReportBook()) { b, i -> b.add(report("$i")) }
        assertEquals(50, b.reports.size)
        assertEquals("51", b.reports.first().id)
        assertTrue(b.reports.none { it.id == "1" })
    }

    @Test fun sameIdIsReplaced() {
        val b = ReportBook().add(report("1")).add(report("2")).add(report("1", "새 결론"))
        assertEquals(listOf("1" to "새 결론", "2" to ""), b.reports.map { it.id to it.conclusion })
    }

    @Test fun removes() = assertEquals(listOf("2"), ReportBook().add(report("1")).add(report("2")).remove("1").reports.map { it.id })

    @Test fun surviveEncoding() {
        val b = ReportBook().add(report("1"))
        assertEquals(b, ReportBook.decode(b.encode()))
        assertThrows<Exception> { ReportBook.decode("x") }
    }

    @Test fun emptySide() {
        assertTrue(Side("A").empty)
        assertTrue(!Side("A", pros = listOf(Fact("가벼움", 1))).empty)
    }
}
