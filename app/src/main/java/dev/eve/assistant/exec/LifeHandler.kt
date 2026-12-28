package dev.eve.assistant.exec

import dev.eve.assistant.data.LifeStore
import eve.core.Action
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 생활 기록장. 저장하지 못했으면 던져서 "적었어요"라고 답하지 않게 한다. */
class LifeHandler(private val store: () -> LifeStore) {
    suspend fun run(action: Action.Life): String = withContext(Dispatchers.IO) { store().run(action) }
}
