package eve.core.call

import eve.core.EveJson
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MissedCallRelayTest {
    private val min = 60_000L
    private val now = 1_000 * min
    private val mom = RelayContact("엄마", "010-1111-2222")
    private val aunt = RelayContact("이모", "010-3333-4444")
    private val config = RelayConfig(enabled = true, watched = listOf(mom), emergency = listOf(aunt))

    private fun call(ago: Long, kind: CallKind = CallKind.MISSED, number: String = "+821011112222") =
        CallEntry(number, now - ago * min, kind)
    private val five = listOf(call(0), call(7), call(14), call(21), call(28))
    private fun plans(c: RelayConfig, calls: List<CallEntry>) = MissedCallRelay.plans(c, calls, now)

    @Test fun fiveMissesTellCallerAndEmergency() {
        val m = plans(config, five).single().messages
        assertEquals(listOf(mom, aunt), m.map { it.to })
        assertTrue("이모 010-3333-4444" in m[0].body)
        assertTrue("엄마(010-1111-2222)" in m[1].body)
    }

    @Test fun notEnoughOrTooOld() {
        assertTrue(plans(config, five.take(4)).isEmpty())
        assertTrue(plans(config, five.take(4) + call(31)).isEmpty())
    }

    @Test fun answeringOrCallingBackResets() {
        assertTrue(plans(config, five + call(10, CallKind.HANDLED)).isEmpty())
        assertEquals(1, plans(config, five + call(29, CallKind.HANDLED)).size)
    }

    @Test fun rejectedIsNotCounted() {
        assertTrue(plans(config, five.take(4) + call(1, CallKind.OTHER)).isEmpty())
        assertEquals(1, plans(config, five + call(1, CallKind.OTHER)).size)
    }

    @Test fun otherPeopleAreIgnored() {
        assertTrue(plans(config, five.take(4) + call(2, number = "01099998888")).isEmpty())
        assertTrue(plans(config, List(5) { call(it.toLong(), number = "") }).isEmpty())
    }

    @Test fun cooldownIsOneHour() {
        fun sent(ago: Long) = config.copy(lastSent = mapOf("01011112222" to now - ago * min))
        assertTrue(plans(sent(59), five).isEmpty())
        assertEquals(1, plans(sent(60), five).size)
        assertEquals(1, plans(sent(-5), five).size) // 시계가 뒤로 바뀌어도 막히지 않게
    }

    @Test fun sirenOnlyWhenTurnedOn() {
        assertFalse(plans(config, five).single().siren)
        assertTrue(plans(config.copy(siren = true), five).single().siren)
    }

    @Test fun sirenStaysQuietForAnHourEvenIfTextFailed() {
        val on = config.copy(siren = true)
        val claimed = MissedCallRelay.claimed(on, plans(on, five), now)
        assertTrue(plans(claimed, five).isEmpty())
        val textFailed = claimed.copy(lastSent = emptyMap())
        assertFalse(plans(textFailed, five).single().siren)
        assertTrue(plans(textFailed.copy(lastSiren = mapOf("01011112222" to now - 60 * min)), five).single().siren)
    }

    @Test fun offOrBeforeEnabling() {
        assertTrue(plans(config.copy(enabled = false), five).isEmpty())
        assertTrue(plans(config.copy(since = now - 7 * min), five).isEmpty())
    }

    @Test fun emergencyChoices() {
        assertEquals(listOf(mom), plans(config.copy(tellEmergency = false), five).single().messages.map { it.to })
        assertTrue(plans(config.copy(emergency = emptyList()), five).isEmpty())
        assertTrue(plans(config.copy(emergency = listOf(mom.copy(number = "+82 10 1111 2222"))), five).isEmpty())
    }

    @Test fun landlineCallerGetsNoText() {
        val home = RelayContact("본가", "02-123-4567")
        val calls = List(5) { call(it.toLong(), number = "021234567") }
        assertEquals(listOf(aunt), plans(config.copy(watched = listOf(home)), calls).single().messages.map { it.to })
        assertFalse(MissedCallRelay.isLandline("010-1111-2222"))
        assertTrue(MissedCallRelay.isLandline("+82 31 123 4567"))
    }

    @Test fun normalizesKoreanNumbers() {
        listOf("010-1111-2222", "+82 10-1111-2222", "+82 010 1111 2222", "00821011112222")
            .forEach { assertEquals("01011112222", MissedCallRelay.normalize(it)) }
    }

    @Test fun configRoundTrips() {
        val c = config.copy(lastSent = mapOf("1" to 2L))
        assertEquals(c, EveJson.decodeFromString(RelayConfig.serializer(), EveJson.encodeToString(RelayConfig.serializer(), c)))
    }
}
