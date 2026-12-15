package eve.core.axiom

import kotlin.coroutines.cancellation.CancellationException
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

    @Synchronized private fun onSuccess() {
        failures = 0
        openedAt = null
        lastSuccessAt = clock()
    }

    @Synchronized private fun onFailure() {
        if (openedAt != null) {
            openedAt = clock() // 시험 실패 → 쿨다운 다시 시작
            return
        }
        failures++
        if (failures >= maxFailures) openedAt = clock()
    }

    private suspend fun <T> guard(block: suspend () -> T): T {
        if (state == State.OPEN) throw AxiomUnavailable("엑시옴 잠시 차단됨")
        return try {
            block().also { onSuccess() }
        } catch (e: CancellationException) {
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
    override suspend fun backup(memoryJson: String) = guard { delegate.backup(memoryJson) }
    override suspend fun deleteAll() = guard { delegate.deleteAll() }
}
