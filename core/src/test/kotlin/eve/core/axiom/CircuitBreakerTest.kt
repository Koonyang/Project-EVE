package eve.core.axiom

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Test

class CircuitBreakerTest {
    private class Fake : AxiomClient {
        var fail: Throwable? = AxiomUnavailable("down")
        var calls = 0
        private fun hit() { calls++; fail?.let { throw it } }
        override suspend fun health(): AxiomHealth { hit(); return AxiomHealth("1") }
        override suspend fun submit(job: AxiomJob): String { hit(); return "id" }
        override suspend fun result(id: String): AxiomResult? { hit(); return null }
        override suspend fun query(q: AxiomQuery): JsonElement { hit(); error("unused") }
        override suspend fun backup(memoryJson: String) = hit()
        override suspend fun deleteAll() = hit()
    }

    private var now = 0L
    private val fake = Fake()
    private val cb = CircuitBreaker(fake, { now })

    @Test fun opensAfterThreeFailures() = runTest {
        repeat(3) { assertFailsWith<AxiomUnavailable> { cb.health() } }
        assertEquals(CircuitBreaker.State.OPEN, cb.state)
        assertFailsWith<AxiomUnavailable> { cb.health() }
        assertEquals(3, fake.calls)
    }

    @Test fun halfOpenAfterCooldownAllowsOneTrial() = runTest {
        repeat(3) { runCatching { cb.health() } }
        now += 600_000
        assertEquals(CircuitBreaker.State.HALF_OPEN, cb.state)
        assertFailsWith<AxiomUnavailable> { cb.health() }
        assertEquals(4, fake.calls)
        assertEquals(CircuitBreaker.State.OPEN, cb.state)
        now += 599_999
        assertFailsWith<AxiomUnavailable> { cb.health() }
        assertEquals(4, fake.calls)
        now += 1
        fake.fail = null
        cb.health()
        assertEquals(CircuitBreaker.State.CLOSED, cb.state)
        assertEquals(now, cb.lastSuccessAt)
    }

    @Test fun successResetsCount() = runTest {
        repeat(2) { runCatching { cb.submit(AxiomJob("k", payload = kotlinx.serialization.json.JsonNull)) } }
        fake.fail = null; cb.health(); fake.fail = AxiomUnavailable("x")
        repeat(2) { runCatching { cb.backup("{}") } }
        assertEquals(CircuitBreaker.State.CLOSED, cb.state)
    }

    @Test fun cancellationIsNotAFailure() = runTest {
        fake.fail = CancellationException("stop")
        repeat(5) { assertFailsWith<CancellationException> { cb.health() } }
        assertEquals(CircuitBreaker.State.CLOSED, cb.state)
    }

    @Test fun rejectedPassesThroughWithoutOpening() = runTest {
        fake.fail = AxiomRejected("bad job")
        repeat(4) { assertFailsWith<AxiomRejected> { cb.health() } }
        assertEquals(CircuitBreaker.State.CLOSED, cb.state)
    }

    @Test fun otherErrorsCountAndSurfaceAsUnavailable() = runTest {
        fake.fail = IllegalStateException("boom")
        repeat(3) { assertFailsWith<AxiomUnavailable> { cb.health() } }
        assertEquals(CircuitBreaker.State.OPEN, cb.state)
    }
}
