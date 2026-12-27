package eve.core.axiom

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.JsonElement

/**
 * 엑시옴이 연속으로 실패하면 coolDownMs 동안 부르지 않는다(배터리·시간 낭비 방지).
 * 쿨다운이 지나면 한 번만 시험하고, 성공하면 다시 정상.
 */
class CircuitBreaker(
    private val delegate: AxiomClient,
    private val clock: () -> Long,
    private val maxFailures: Int = 3,
    private val coolDownMs: Long = 600_000,
) : AxiomClient {
    enum class State { CLOSED, OPEN, HALF_OPEN }

    private var failures = 0
    private var openedAt: Long? = null

    @get:Synchronized
    val state: State
        get() {
            val at = openedAt ?: return State.CLOSED
            return if (clock() - at >= coolDownMs) State.HALF_OPEN else State.OPEN
        }

    @Volatile
    var lastSuccessAt: Long? = null
        private set

    private var trialInFlight = false

    /** 사용자가 직접 '연결 테스트'를 누를 때 차단을 풀고 바로 다시 시도하게 한다. */
    @Synchronized fun reset() {
        failures = 0
        openedAt = null
        trialInFlight = false
    }

    /** 부를 수 있으면 true. half-open이면 시험 한 번만 허락한다. */
    @Synchronized private fun admit(): Boolean = when (state) {
        State.CLOSED -> true
        State.OPEN -> false
        State.HALF_OPEN -> if (trialInFlight) false else { trialInFlight = true; true }
    }

    @Synchronized private fun onSuccess() {
        trialInFlight = false
        failures = 0
        openedAt = null
        lastSuccessAt = clock()
    }

    @Synchronized private fun onFailure() {
        trialInFlight = false
        if (openedAt != null) {
            openedAt = clock() // 시험 실패 → 쿨다운 다시 시작
            return
        }
        failures++
        if (failures >= maxFailures) openedAt = clock()
    }

    private suspend fun <T> guard(block: suspend () -> T): T {
        if (!admit()) throw AxiomUnavailable("엑시옴 잠시 차단됨")
        return try {
            block().also { onSuccess() }
        } catch (e: TimeoutCancellationException) {
            onFailure() // 응답이 너무 느림
            throw e
        } catch (e: CancellationException) {
            synchronized(this) { trialInFlight = false }
            throw e
        } catch (e: AxiomRejected) {
            onSuccess() // 서버는 응답했다
            throw e
        } catch (e: AxiomUnavailable) {
            onFailure()
            throw e
        } catch (e: Exception) {
            onFailure()
            throw AxiomUnavailable(e.message ?: e.javaClass.simpleName, e)
        }
    }

    override suspend fun health() = guard { delegate.health() }
    override suspend fun submit(job: AxiomJob) = guard { delegate.submit(job) }
    override suspend fun result(id: String) = guard { delegate.result(id) }
    override suspend fun query(q: AxiomQuery): JsonElement = guard { delegate.query(q) }
    override suspend fun vaultPut(sealed: ByteArray) = guard { delegate.vaultPut(sealed) }
    override suspend fun vaultList() = guard { delegate.vaultList() }
    override suspend fun vaultGet(id: String) = guard { delegate.vaultGet(id) }
    override suspend fun deleteAll() = guard { delegate.deleteAll() }
}
