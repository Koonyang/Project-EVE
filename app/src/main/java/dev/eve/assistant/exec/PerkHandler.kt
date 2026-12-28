package dev.eve.assistant.exec

import dev.eve.assistant.data.PerkStore
import eve.core.Action
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 혜택 지갑. */
class PerkHandler(private val store: () -> PerkStore) {
    suspend fun run(action: Action.Perks): String = withContext(Dispatchers.IO) { store().run(action) }
}
