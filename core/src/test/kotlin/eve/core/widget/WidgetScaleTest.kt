package eve.core.widget

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class WidgetScaleTest {
    private val tapped = Box(70f, 1000f, 297f, 1250f)

    @Test fun findsTheShrunkWidget() {
        val widget = Box(71f, 1000f, 259f, 1208f)
        val seen = listOf(Box(0f, 0f, 1080f, 2340f), Box(70f, 1000f, 1010f, 1208f), widget, Box(300f, 1000f, 488f, 1208f))
        assertEquals(0.83f, assertNotNull(WidgetScale.of(tapped, seen)), 0.01f)
    }

    @Test fun sameSizeIsOne() = assertEquals(1f, WidgetScale.of(tapped, listOf(tapped)))

    @Test fun unknownWhenNothingMatches() {
        assertNull(WidgetScale.of(tapped, emptyList()))
        assertNull(WidgetScale.of(tapped, listOf(Box(70f, 1000f, 1010f, 1208f), Box(70f, 1000f, 80f, 1011f))))
        assertNull(WidgetScale.of(Box(0f, 0f, 0f, 0f), listOf(tapped)))
    }
}
