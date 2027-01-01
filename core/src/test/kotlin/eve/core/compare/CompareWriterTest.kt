package eve.core.compare

import eve.core.ChatApiException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CompareWriterTest {
    private val plain = "확인한 내용을 표로 정리했어요. 결론은 표를 보고 판단해 주세요."
    private fun sec(key: String, text: String = "$key 글이에요.", sources: String = "[1]") = """{"key":"$key","text":"$text","sources":$sources}"""
    private fun reply(vararg sections: String, conclusion: String = "버즈가 통화에 나아요.") =
        """{"conclusion":"$conclusion","sections":[${sections.joinToString(",")}]}"""
    private suspend fun write(json: String, r: CompareReport = sampleReport()) = CompareWriter(FakeClient { _, _ -> json }).write(r)

    @Test fun writesConclusionAndSections() = runTest {
        val c = FakeClient { _, _ -> reply(sec("recommend"), sec("reviews"), sec("price"), sec("performance"), sec("price", "또 가격"), sec("etc")) }
        val r = CompareWriter(c).write(sampleReport())
        assertEquals("버즈가 통화에 나아요.", r.conclusion)
        assertEquals(listOf("가격", "성능", "사용자 평가", "이런 사람에게 추천"), r.sections.map { it.title })
        assertEquals("price 글이에요.", r.sections.first().text)
        assertEquals(1, c.sent.size)
        assertTrue(c.tools.single().isEmpty())
        assertTrue("http" !in c.sent.single())
    }

    @Test fun unknownNumberInConclusionIsReplaced() = runTest {
        val r = write(reply(sec("price"), conclusion = "77,000원이 더 싸요"))
        assertEquals(plain, r.conclusion)
        assertEquals(1, r.sections.size)
    }

    @Test fun lowestPriceClaimAndTooLongAreReplaced() = runTest {
        assertEquals(plain, write(reply(conclusion = "에어팟이 최저가예요")).conclusion)
        assertEquals(plain, write(reply(conclusion = "가".repeat(301))).conclusion)
        assertEquals(plain, write(reply(conclusion = "")).conclusion)
    }

    /** 표의 출처 번호는 아는 숫자가 아니다. */
    @Test fun sourceNumberIsNotAKnownNumber() = runTest { assertEquals(plain, write(reply(conclusion = "3배 더 좋아요")).conclusion) }

    @Test fun badSectionIsDroppedAlone() = runTest {
        assertEquals(listOf("성능"), write(reply(sec("price", "77,000원이에요"), sec("performance"))).sections.map { it.title })
    }

    @Test fun sectionWithoutSourceIsDropped() = runTest {
        val r = write(reply(sec("price", sources = "[]"), sec("performance", sources = "[99]"), sec("reviews", sources = "[99,2,2]"), sec("recommend", sources = "[]")))
        assertEquals(listOf("사용자 평가" to listOf(2), "이런 사람에게 추천" to emptyList()), r.sections.map { it.title to it.sources })
    }

    @Test fun modelNumberIsFine() = runTest {
        val s = sampleReport()
        assertEquals("아이폰 16이 나아요.", write(reply(conclusion = "아이폰 16이 나아요."), s.copy(a = s.a.copy(name = "아이폰 16"))).conclusion)
    }

    @Test fun serviceUsesCriteria() = runTest {
        val r = sampleReport(product = false, focus = listOf("데이터"))
        assertEquals(listOf("기준별 비교"), write(reply(sec("price"), sec("criteria")), r).sections.map { it.title })
    }

    @Test fun brokenJsonIsAskedOnceMore() = runTest {
        val c = FakeClient { _, n -> if (n == 0) "음" else reply(sec("price")) }
        assertEquals(1, CompareWriter(c).write(sampleReport()).sections.size)
    }

    @Test fun tableSurvivesFailure() = runTest {
        val r = sampleReport()
        for (c in listOf(FakeClient { _, _ -> throw ChatApiException("한도") }, FakeClient { _, _ -> "음" })) {
            assertEquals(r.copy(conclusion = plain), CompareWriter(c).write(r))
        }
    }

    @Test fun cancelIsNotSwallowed() {
        assertThrows<CancellationException> { runTest { CompareWriter(FakeClient { _, _ -> throw CancellationException("멈춤") }).write(sampleReport()) } }
    }

    @Test fun markdownIsRemoved() = runTest { assertFalse("*" in write(reply(conclusion = "**버즈**가 나아요.")).conclusion) }

    @Test fun sameNumberWrittenDifferentlyIsKept() = runTest {
        val r = sampleReport(b = Side("에어팟", rating = Rating(4.0, 100, 3)))
        val text = "에어팟은 5점 만점에 4점이에요."
        assertEquals(text, write(reply(conclusion = text), r).conclusion)
    }

    /** 글쓰기가 늦어도 조사한 표는 남는다. */
    @Test fun slowWritingKeepsTheTable() = runTest {
        val slow = object : eve.core.ChatClient {
            override suspend fun complete(messages: List<eve.core.ChatMessage>, tools: List<eve.core.ToolSpec>): eve.core.ChatMessage = kotlinx.coroutines.awaitCancellation()
        }
        assertEquals(sampleReport().copy(conclusion = plain), CompareWriter(slow).write(sampleReport()))
    }
}
