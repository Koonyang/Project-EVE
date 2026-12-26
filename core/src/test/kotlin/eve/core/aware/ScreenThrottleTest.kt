package eve.core.aware

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ScreenThrottleTest {
    @Test fun dedupe() { val t = ScreenThrottle(); assertFalse(t.seen("a")); assertTrue(t.seen("a")) }
    @Test fun lruEvicts() { val t = ScreenThrottle(maxSeen = 2); t.seen("a"); t.seen("b"); t.seen("c"); assertFalse(t.seen("a")) }
    @Test fun perApp() {
        val t = ScreenThrottle()
        assertTrue(t.allow("p", 0)); assertFalse(t.allow("p", 59_999)); assertTrue(t.allow("q", 1)); assertTrue(t.allow("p", 60_000))
    }
    @Test fun waitsUntilAllowed() {
        val t = ScreenThrottle()
        assertEquals(0, t.waitMs("p", 0))
        t.allow("p", 0)
        assertEquals(40_000, t.waitMs("p", 20_000)); assertEquals(0, t.waitMs("p", 70_000))
    }
    @Test fun knownDoesNotRecord() { val t = ScreenThrottle(); assertFalse(t.known("a")); assertFalse(t.seen("a")); assertTrue(t.known("a")) }
}
