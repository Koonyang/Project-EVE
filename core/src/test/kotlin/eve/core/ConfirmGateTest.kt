package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ConfirmGateTest {
    @Test fun refusesWhenNoUiVisible() = runTest {
        val gate = ConfirmGate()
        assertFalse(gate.ask("문자", "x"))
        assertNull(gate.pending.value)
    }

    @Test fun waitsForAnswerWhenUiVisible() = runTest {
        val gate = ConfirmGate()
        gate.setUiVisible(true)
        val r = async { gate.ask("문자", "x") }
        runCurrent()
        assertEquals("문자", gate.pending.value?.title)
        gate.answer(true)
        assertTrue(r.await())
        assertNull(gate.pending.value)
    }

    @Test fun hidingUiCancelsPending() = runTest {
        val gate = ConfirmGate()
        gate.setUiVisible(true)
        val r = async { gate.ask("전화", "x") }
        runCurrent()
        gate.setUiVisible(false)
        assertFalse(r.await())
    }

    @Test fun visibilityIsCounted() = runTest {
        val gate = ConfirmGate()
        gate.setUiVisible(true)
        gate.setUiVisible(true)
        gate.setUiVisible(false)
        val r = async { gate.ask("전화", "x") }
        runCurrent()
        assertEquals("전화", gate.pending.value?.title)
        gate.answer(false)
        assertFalse(r.await())
    }
}
