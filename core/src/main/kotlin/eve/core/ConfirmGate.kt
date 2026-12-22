package eve.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ConfirmRequest(val title: String, val detail: String)

/**
 * 문자·전화처럼 되돌릴 수 없는 동작 전에 사용자 확인을 받는다.
 * 확인 UI를 그릴 화면이 하나도 없으면 즉시 거절한다(보이지 않는 대기로 멈추지 않도록).
 */
class ConfirmGate {
    private val _pending = MutableStateFlow<ConfirmRequest?>(null)
    val pending: StateFlow<ConfirmRequest?> = _pending.asStateFlow()
    private val mutex = Mutex()
    @Volatile private var deferred: CompletableDeferred<Boolean>? = null
    @Volatile private var visibleCount = 0

    /** 확인 UI를 그릴 화면이 지금 하나라도 있는지. */
    val uiVisible: Boolean get() = visibleCount > 0

    /** 확인 UI를 그리는 화면이 나타나면 true, 사라지면 false. 화면 수를 센다. */
    @Synchronized
    fun setUiVisible(visible: Boolean) {
        visibleCount = (visibleCount + if (visible) 1 else -1).coerceAtLeast(0)
        if (visibleCount == 0) deferred?.complete(false)
    }

    suspend fun ask(title: String, detail: String): Boolean = mutex.withLock {
        val d = CompletableDeferred<Boolean>()
        synchronized(this) {
            if (visibleCount == 0) return false
            deferred = d
        }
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
