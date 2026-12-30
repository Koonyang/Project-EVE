package eve.core.card

/** 빌레 카드의 종류. 먼저 적힌 것이 위에 뜬다. [holdMs]가 없으면 누를 때까지 남는다. */
enum class CardKind(val holdMs: Long?) {
    /** 끝난 일. 잠깐 보이고 비켜 준다. */
    RESULT(6_000),
    /** 놓치면 안 되는 때. */
    ALARM(null),
    /** 답이나 확인이 필요한 말. */
    ASK(null),
}

/** 띄울 카드 더미. 하나씩 보여 주고 나머지는 기다린다. 같은 [K]로 다시 넣으면 내용을 바꾼다. */
class CardDeck<K, C> {
    private class Entry<K, C>(val key: K, val kind: CardKind, val card: C)

    private val entries = ArrayList<Entry<K, C>>()

    fun put(key: K, kind: CardKind, card: C) {
        remove(key)
        entries += Entry(key, kind, card)
    }

    fun remove(key: K) { entries.removeAll { it.key == key } }

    fun clear() = entries.clear()

    /** 지금 보일 카드: 종류 순서대로, 같은 종류면 새것부터. */
    fun top(): C? = entries.withIndex().minWithOrNull(compareBy({ it.value.kind }, { -it.index }))?.value?.card
}
