package dev.eve.assistant.exec

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ConfirmRequest(val title: String, val detail: String)

/** 문자·전화처럼 되돌릴 수 없는 동작 전에 사용자 확인을 받는다. 화면이 닫히면 answer(false). */
class ConfirmGate {
    private val _pending = MutableStateFlow<ConfirmRequest?>(null)
    val pending: StateFlow<ConfirmRequest?> = _pending.asStateFlow()
    private val mutex = Mutex()
    @Volatile private var deferred: CompletableDeferred<Boolean>? = null

    suspend fun ask(title: String, detail: String): Boolean = mutex.withLock {
        val d = CompletableDeferred<Boolean>()
        deferred = d
        _pending.value = ConfirmRequest(title, detail)
        try {
            d.await()
        } finally {
            _pending.value = null
            deferred = null
        }
    }

    fun answer(ok: Boolean) {
        deferred?.complete(ok)
    }
}
