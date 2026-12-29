package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class SimilarContactsTest {
    private val names = listOf("최서율", "박채윤", "김수현", "엄마", "이민수 팀장", "치과", "John Smith")

    @Test fun findsMisheardNames() {
        for (q in listOf("최소율", "최소열", "최소일", "최서률", "최 서율", "소율")) assertEquals(listOf("최서율"), SimilarContacts.of(q, names), q)
        assertEquals(listOf("박채윤"), SimilarContacts.of("박재윤", names))
        assertEquals(listOf("이민수 팀장"), SimilarContacts.of("이민서", names))
        assertEquals(listOf("John Smith"), SimilarContacts.of("jon smith", names))
    }

    @Test fun differentNamesAreNotSimilar() {
        for (q in listOf("정우성", "아빠", "박영희", "율", "")) assertEquals(emptyList(), SimilarContacts.of(q, names), q)
    }

    @Test fun closestComesFirstAndAtMostThree() =
        assertEquals(listOf("김지우", "김지유", "김지후"), SimilarContacts.of("김지우", listOf("김지유", "김지후", "김지오", "김지우")))

    @Test fun resultNamesPeopleOnlyWhenSimilar() {
        assertEquals("'정우성'과 일치하는 연락처 없음", SimilarContacts.notFound("정우성", names))
        assertTrue("\"최서율\"" in SimilarContacts.notFound("최소율", names))
    }

    /** AI가 묻지 않고 밀어붙이는 경우. 도구를 차례로 부르고 마지막에 답한다. 실제로 실행된 동작을 돌려준다. */
    private suspend fun push(user: String, vararg calls: Pair<String, String>): Pair<List<Action>, List<ChatMessage>> {
        val ran = mutableListOf<Action>()
        var i = 0
        val client = object : ChatClient {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage =
                calls.getOrNull(i++)?.let { (n, a) -> ChatMessage("assistant", null, listOf(ToolCall("c$i", function = FunctionCall(n, a)))) }
                    ?: ChatMessage("assistant", "최서율 말이에요?")
        }
        val history = mutableListOf<ChatMessage>()
        Agent(client, { a ->
            ran += a
            when (a) {
                is Action.FindContact -> when (a.name) {
                    "최서율" -> "최서율: 01011112222"
                    "김수현" -> "김수현: 01033334444"
                    else -> SimilarContacts.notFound(a.name, names)
                }
                else -> "문자 전송함"
            }
        }).run(history, user)
        return ran.filter { it !is Action.FindContact } to history
    }

    private fun find(n: String) = "find_contact" to """{"name":"$n"}"""
    private fun sms(to: String) = "send_sms" to """{"to":"$to","body":"늦어"}"""

    @Test fun guessedPersonIsNotContactedBeforeAsking() = runTest {
        val (sent, history) = push("최소율한테 늦는다고 보내줘", find("최소율"), find("최서율"), sms("01011112222"))
        assertEquals(emptyList(), sent)
        assertFalse(history.any { it.role == "tool" && "01011112222" in it.content.orEmpty() })
    }

    @Test fun surePeopleAreStillContacted() = runTest {
        assertEquals(listOf<Action>(Action.SendSms("01033334444", "늦어")),
            push("최소율이랑 김수현한테 늦는다고", find("최소율"), find("김수현"), sms("01033334444"), sms("01011112222")).first)
        assertEquals(1, push("최소율 말고 010-5555-6666으로 보내", find("최소율"), sms("01055556666")).first.size)
        assertEquals(1, push("최서율한테 늦는다고", find("최서율"), sms("01011112222")).first.size)
    }
}
