package dev.eve.assistant.wake

import dev.eve.assistant.card.Card
import dev.eve.assistant.card.VilleCards
import eve.core.card.CardKind

/**
 * 이름 호출 대화 중에 뜨는 빌레 카드. 누르면 대화를 끝낸다.
 * 접근성 서비스가 꺼져 있으면 아무것도 띄우지 않는다(목소리만으로 진행).
 */
class WakeBubble(private val onTap: () -> Unit) {
    fun show(text: String) = VilleCards.live(Card("live", CardKind.ASK, "대화 중", null, text, onTap = onTap))

    fun hide() = VilleCards.live(null)
}
