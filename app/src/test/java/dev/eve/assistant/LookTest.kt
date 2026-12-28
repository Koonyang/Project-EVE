package dev.eve.assistant

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.MENU
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 화면 모양의 규칙. */
@RunWith(RobolectricTestRunner::class)
class LookTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test fun everyMenuHasItsOwnIcon() {
        val icons = MENU.flatMap { it.items }.map { it.icon.name }
        assertEquals(icons.distinct(), icons)
    }

    @Test fun controlsAndTextStandOut() {
        for (bg in listOf(EveColors.Bg, EveColors.BgTop, EveColors.Card)) {
            assertTrue(contrast(EveColors.ControlLine, bg) >= 3f)
            assertTrue(contrast(EveColors.SubText, bg) >= 4.5f)
        }
    }
}
