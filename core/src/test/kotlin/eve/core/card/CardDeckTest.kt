package eve.core.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CardDeckTest {
    private val deck = CardDeck<String, String>()

    @Test fun `결과, 알람, 질문 순서로 보이고 비키면 다음 것이 나온다`() {
        deck.put("q", CardKind.ASK, "질문")
        deck.put("a", CardKind.ALARM, "알람")
        deck.put("r", CardKind.RESULT, "결과")
        assertEquals("결과", deck.top())
        deck.remove("r")
        assertEquals("알람", deck.top())
        deck.remove("a")
        assertEquals("질문", deck.top())
        deck.remove("q")
        assertNull(deck.top())
    }

    @Test fun `같은 종류는 새것이 먼저, 같은 키는 바꿔 넣는다`() {
        deck.put("1", CardKind.ASK, "하나")
        deck.put("2", CardKind.ASK, "둘")
        assertEquals("둘", deck.top())
        deck.put("1", CardKind.ASK, "하나 고침")
        assertEquals("하나 고침", deck.top())
        deck.remove("1")
        assertEquals("둘", deck.top())
    }

    @Test fun `결과만 저절로 사라진다`() {
        assertEquals(listOf(CardKind.RESULT), CardKind.entries.filter { it.holdMs != null })
    }
}
