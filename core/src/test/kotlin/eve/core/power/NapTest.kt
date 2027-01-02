package eve.core.power

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class NapTest {
    private fun at(percent: Int, charging: Boolean = false, saving: Boolean = false) = PowerNow(percent, charging, saving)

    @Test fun asksOnceFromFifteenPercent() {
        assertEquals(NapPhase.AWAKE to NapMove.NONE, Nap.next(NapPhase.AWAKE, at(16)))
        assertEquals(NapPhase.ASKED to NapMove.ASK, Nap.next(NapPhase.AWAKE, at(15)))
        assertEquals(NapPhase.ASKED to NapMove.NONE, Nap.next(NapPhase.ASKED, at(3)))
    }

    @Test fun staysQuietWhileChargingSavingOrOff() {
        assertEquals(NapMove.NONE, Nap.next(NapPhase.AWAKE, at(5, charging = true)).second)
        assertEquals(NapMove.NONE, Nap.next(NapPhase.AWAKE, at(5, saving = true)).second)
        assertEquals(NapMove.NONE, Nap.next(NapPhase.AWAKE, at(5), enabled = false).second)
    }

    @Test fun sleepsOnlyAfterApprovalAndSaving() {
        assertEquals(NapPhase.ASKED to NapMove.NONE, Nap.next(NapPhase.ASKED, at(10, saving = true)))
        assertEquals(NapPhase.WAITING to NapMove.NONE, Nap.next(NapPhase.WAITING, at(10)))
        assertEquals(NapPhase.ASLEEP to NapMove.SLEEP, Nap.next(NapPhase.WAITING, at(10, saving = true)))
    }

    @Test fun wakesOnChargingOrSavingOff() {
        assertEquals(NapPhase.AWAKE to NapMove.WAKE, Nap.next(NapPhase.ASLEEP, at(10, charging = true, saving = true)))
        assertEquals(NapPhase.ASKED to NapMove.WAKE, Nap.next(NapPhase.ASLEEP, at(10)), "충전 전이라 다시 묻지 않는다")
        assertEquals(NapPhase.AWAKE to NapMove.WITHDRAW, Nap.next(NapPhase.ASKED, at(10, charging = true)))
    }
}
