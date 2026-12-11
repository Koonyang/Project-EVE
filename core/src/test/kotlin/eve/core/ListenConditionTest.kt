package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ListenConditionTest {
    @Test fun stripsQuotes() = assertEquals("우리집", normalizeSsid("\"우리집\""))
    @Test fun unknownIsNull() = assertNull(normalizeSsid("<unknown ssid>"))
    @Test fun blankIsNull() = assertNull(normalizeSsid("  "))
    @Test fun otherWifiListens() = assertTrue(shouldListen(true, false, "\"카페\"", "우리집"))
    @Test fun homeWifiSilent() = assertFalse(shouldListen(true, false, "\"우리집\"", "우리집"))
    @Test fun screenOnSilent() = assertFalse(shouldListen(true, true, null, "우리집"))
    @Test fun disabledSilent() = assertFalse(shouldListen(false, false, null, null))
    @Test fun noHomeSetListens() = assertTrue(shouldListen(true, false, null, null))
}

class ListenFailClosedTest {
    @Test fun wifiConnectedButUnknownSsidTreatedAsHome() =
        assertFalse(shouldListen(true, false, "<unknown ssid>", "우리집", wifiConnected = true))

    @Test fun noWifiListens() = assertTrue(shouldListen(true, false, null, "우리집", wifiConnected = false))

    @Test fun otherKnownWifiListens() = assertTrue(shouldListen(true, false, "\"카페\"", "우리집", wifiConnected = true))
}
