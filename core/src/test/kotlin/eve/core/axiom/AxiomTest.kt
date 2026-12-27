package eve.core.axiom

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import org.junit.jupiter.api.Test

class AxiomTest {
    private val health = AxiomHealth("1", setOf("routine_suggest"))

    @Test fun effectiveModeOffWhenUnsupportedOrNoHealth() {
        assertEquals(AxiomMode.OFF, effectiveMode(AxiomMode.PRIMARY, null, AxiomFeature.ROUTINE_SUGGEST))
        assertEquals(AxiomMode.OFF, effectiveMode(AxiomMode.ASSIST, health, AxiomFeature.BACKUP))
        assertEquals(AxiomMode.ASSIST, effectiveMode(AxiomMode.ASSIST, health, AxiomFeature.ROUTINE_SUGGEST))
    }

    @Test fun withAxiomOffAndAssistUseLocal() = runTest {
        var calls = 0
        for (m in listOf(AxiomMode.OFF, AxiomMode.ASSIST)) {
            assertEquals("local", withAxiom(m, remote = { calls++; "remote" }, local = { "local" }))
        }
        assertEquals(0, calls)
    }

    @Test fun withAxiomPrimaryUsesRemote() = runTest {
        assertEquals("remote", withAxiom(AxiomMode.PRIMARY, remote = { "remote" }, local = { "local" }))
    }

    @Test fun withAxiomPrimaryFallsBackOnError() = runTest {
        assertEquals("local", withAxiom(AxiomMode.PRIMARY, remote = { throw AxiomUnavailable("x") }, local = { "local" }))
    }

    @Test fun withAxiomPrimaryFallsBackOnTimeout() = runTest {
        val out = withAxiom(AxiomMode.PRIMARY, remote = { delay(10_000); "remote" }, local = { "local" })
        assertEquals("local", out)
        assertEquals(4000, currentTime)
    }

    @Test fun withAxiomPropagatesOuterCancellation() = runTest {
        var localCalled = false
        val job = launch {
            withAxiom(AxiomMode.PRIMARY, remote = { delay(1_000); "r" }, local = { localCalled = true; "l" })
        }
        launch { delay(100); job.cancel() }
        advanceUntilIdle()
        assertTrue(job.isCancelled)
        assertEquals(false, localCalled)
    }

    @Test fun noopHealthEmptyAndCallsThrow() = runTest {
        assertEquals(emptySet(), NoopAxiomClient.health().features)
        assertFailsWith<AxiomUnavailable> { NoopAxiomClient.submit(AxiomJob("k", payload = JsonNull)) }
        assertFailsWith<AxiomUnavailable> { NoopAxiomClient.vaultPut(ByteArray(1)) }
    }
}
