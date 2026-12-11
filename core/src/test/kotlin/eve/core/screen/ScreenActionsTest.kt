package eve.core.screen

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ScreenActionsTest {
    private fun p(name: String, args: String) = ScreenTools.parse(name, args)

    @Test fun parsesEachTool() {
        assertEquals(ScreenAction.Tap(3), p("tap", """{"index":3}""").getOrThrow())
        assertEquals(ScreenAction.TapXY(10, 20, "보상"), p("tap_xy", """{"x":10,"y":20,"label":"보상"}""").getOrThrow())
        assertEquals(ScreenAction.TypeText(2, "수학"), p("type_text", """{"index":2,"text":"수학"}""").getOrThrow())
        assertEquals(ScreenAction.Scroll(null, false), p("scroll", """{"direction":"down"}""").getOrThrow())
        assertEquals(ScreenAction.Scroll(4, true), p("scroll", """{"direction":"up","index":4}""").getOrThrow())
        assertEquals(ScreenAction.Back, p("back", "").getOrThrow())
        assertEquals(ScreenAction.Wait(2), p("wait", """{"seconds":2}""").getOrThrow())
        assertEquals(ScreenAction.NeedScreenshot, p("need_screenshot", "{}").getOrThrow())
        assertEquals(ScreenAction.Done("출석했어요"), p("done", """{"summary":"출석했어요"}""").getOrThrow())
        assertEquals(ScreenAction.Fail("못 찾음"), p("fail", """{"reason":"못 찾음"}""").getOrThrow())
    }

    @Test fun tapXYRangeChecked() = assertTrue(p("tap_xy", """{"x":1001,"y":5,"label":"a"}""").isFailure)
    @Test fun tapXYNeedsLabel() = assertTrue(p("tap_xy", """{"x":1,"y":5,"label":"  "}""").isFailure)

    @Test fun waitRange() {
        assertTrue(p("wait", """{"seconds":0}""").isFailure)
        assertTrue(p("wait", """{"seconds":6}""").isFailure)
        assertEquals(ScreenAction.Wait(3), p("wait", """{"seconds":3}""").getOrThrow())
    }

    @Test fun scrollDirection() {
        assertTrue((p("scroll", """{"direction":"up"}""").getOrThrow() as ScreenAction.Scroll).up)
        assertFalse((p("scroll", """{"direction":"down"}""").getOrThrow() as ScreenAction.Scroll).up)
        assertTrue(p("scroll", """{"direction":"left"}""").isFailure)
    }

    @Test fun unknownToolFails() = assertTrue(p("swipe", "{}").isFailure)

    @Test fun riskyWords() {
        assertTrue(isRisky("결제하기"))
        assertTrue(isRisky(" 구매 "))
        assertTrue(isRisky("메시지 보내기"))
        assertFalse(isRisky("출석체크"))
        assertFalse(isRisky("보상 받기"))
    }

    @Test fun specsNames() = assertEquals(
        setOf("tap", "tap_xy", "type_text", "scroll", "back", "wait", "need_screenshot", "done", "fail"),
        ScreenTools.specs.map { it.function.name }.toSet(),
    )

    @Test fun describeLines() {
        assertEquals("tap 3", ScreenAction.Tap(3).describe())
        assertEquals("type 2 \"수학\"", ScreenAction.TypeText(2, "수학").describe())
        assertEquals("back", ScreenAction.Back.describe())
        assertEquals("wait 1", ScreenAction.Wait(1).describe())
    }
}
