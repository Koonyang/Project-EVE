package eve.core.update

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class BlockerGateTest {
    private val gate = BlockerGate()

    @Test
    fun `켜져 있으면 설정으로 보내고 끄고 오면 한 번 이어간다`() {
        assertTrue(gate.onInstall(on = true, now = 0))
        assertTrue(gate.onReturn(on = false, now = 5_000))
        assertFalse(gate.onReturn(on = false, now = 6_000))
    }

    @Test
    fun `안 끄고 오면 이어가지 않는다`() {
        gate.onInstall(on = true, now = 0)
        assertFalse(gate.onReturn(on = true, now = 5_000))
    }

    @Test
    fun `꺼져 있으면 바로 설치하고 돌아와도 다시 설치하지 않는다`() {
        assertFalse(gate.onInstall(on = false, now = 0))
        assertFalse(gate.onReturn(on = false, now = 5_000))
        assertFalse(gate.onBlocked(on = false, now = 6_000))
    }

    @Test
    fun `한참 뒤에 돌아오면 이어가지 않는다`() {
        gate.onInstall(on = true, now = 0)
        assertFalse(gate.onReturn(on = false, now = 11 * 60_000))
    }

    @Test
    fun `상태를 못 읽으면 막힌 뒤에 보내되 되풀이하지 않는다`() {
        assertFalse(gate.onInstall(on = null, now = 0))
        assertTrue(gate.onBlocked(on = null, now = 1_000))
        assertTrue(gate.onReturn(on = null, now = 5_000))
        assertFalse(gate.onBlocked(on = null, now = 6_000))
        // 사용자가 설치를 다시 누르면 새로 시작
        assertFalse(gate.onInstall(on = null, now = 7_000))
        assertTrue(gate.onBlocked(on = null, now = 8_000))
    }
}
