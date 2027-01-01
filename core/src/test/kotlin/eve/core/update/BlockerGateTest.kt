package eve.core.update

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class BlockerGateTest {
    private val gate = BlockerGate()

    @Test
    fun `보냈다가 돌아오면 한 번만 이어간다`() {
        assertFalse(gate.onReturn(now = 0))
        gate.onSent(now = 1_000)
        assertTrue(gate.onReturn(now = 5_000))
        assertFalse(gate.onReturn(now = 6_000))
    }

    @Test
    fun `한참 뒤에 돌아오면 이어가지 않는다`() {
        gate.onSent(now = 0)
        assertFalse(gate.onReturn(now = 11 * 60_000))
    }
}
