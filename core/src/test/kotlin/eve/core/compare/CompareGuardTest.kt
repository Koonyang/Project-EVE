package eve.core.compare

import eve.core.Action
import eve.core.ChatMessage
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CompareGuardTest {
    private fun guard(vararg said: String) = CompareGuard(said.map { ChatMessage("user", it) })
    private fun ask(a: String, b: String) = Action.CompareReport(a, b, emptyList(), true)

    /** "프로"는 둘 다에 있어서, 말했다고 상대까지 말한 것은 아니다. */
    @Test fun inventedSideIsStoppedOnce() {
        val g = guard("에어팟 프로 다른 거랑 비교해줘")
        val a = ask("에어팟 프로 2세대", "갤럭시 버즈 3 프로")
        assertTrue("갤럭시 버즈 3 프로" in g.block(a)!!)
        assertNull(g.block(a), "다르게 부른 이름이면 다시 불러 진행할 수 있다")
    }
    @Test fun saidSidesPass() {
        assertNull(guard("에어팟 프로랑 버즈 프로 비교해줘").block(ask("애플 에어팟 프로 2", "삼성 갤럭시 버즈 프로")))
        assertNull(guard("아이폰 16이랑 15 비교").block(ask("아이폰 16", "아이폰 15")))
        assertNull(guard("에어팟 프로 1세대 2세대 비교").block(ask("에어팟 프로 1", "에어팟 프로 2")))
        assertNull(guard("skt랑 kt 5g 요금제").block(ask("SKT 5G 요금제", "KT 5G 요금제")))
    }
    /** 앞에서 나온 이름이나 빌레가 권한 이름도 된다. 도구 결과는 사용자가 본 말이 아니다. */
    @Test fun earlierTalkCounts() {
        val h = listOf(ChatMessage("user", "에어팟 비교해줘"), ChatMessage("assistant", "버즈랑 비교할까요?"), ChatMessage("user", "응"))
        assertNull(CompareGuard(h).block(ask("에어팟", "갤럭시 버즈")))
        assertTrue(CompareGuard(listOf(h[0], ChatMessage("tool", "버즈"))).block(ask("에어팟", "갤럭시 버즈")) != null)
    }
    @Test fun otherActionsPass() = assertEquals(null, guard("x").block(Action.ReadPage("https://a.kr")))
}
