package eve.core.axiom

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class HealthAfterWakingTest {
    private class Sleepy(val failures: Int, val error: () -> Exception) : AxiomClient by NoopAxiomClient {
        var calls = 0
        override suspend fun health(): AxiomHealth = if (++calls <= failures) throw error() else AxiomHealth("1")
    }

    @Test fun waitsForSleepingServer() = runBlocking<Unit> {
        val c = Sleepy(2) { AxiomUnavailable("잠듦") }
        assertEquals("1", c.healthAfterWaking(waitMs = 1).version)
        assertEquals(3, c.calls)
    }

    @Test fun givesUpAndDoesNotRetryRejection() = runBlocking<Unit> {
        val dead = Sleepy(9) { AxiomUnavailable("꺼짐") }
        assertFailsWith<AxiomUnavailable> { dead.healthAfterWaking(waitMs = 1) }
        assertEquals(3, dead.calls)
        val wrong = Sleepy(9) { AxiomRejected("주소") }
        assertFailsWith<AxiomRejected> { wrong.healthAfterWaking(waitMs = 1) }
        assertEquals(1, wrong.calls)
    }
}
