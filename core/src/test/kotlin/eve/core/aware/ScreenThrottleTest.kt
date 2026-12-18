package eve.core.aware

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
}
