package dev.eve.assistant.exec

import dev.eve.assistant.data.MemoryStore
import eve.core.Action
import eve.core.memory.TalkKeeper
import eve.core.memory.forgetText
import eve.core.memory.recallText

/** 장기 기억과 지난 대화 요약. */
class MemoryHandler(private val memory: MemoryStore, private val talks: TalkKeeper) {
    fun run(action: Action.Memory): String = when (action) {
        is Action.Remember -> { memory.add(action.fact, action.topic); "기억함: ${action.fact}" }
        is Action.RecallMemory -> recallText(action.query, memory.recall(action.query), talks.recall(action.query))
        is Action.Forget -> {
            val gone = memory.remove(action.fact).map { it.text }
            forgetText(action.fact, gone, talks.forget(listOf(action.fact) + gone))
        }
    }
}
