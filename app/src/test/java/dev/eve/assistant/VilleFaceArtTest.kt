package dev.eve.assistant

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.card.VilleFaceArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 미리 계산한 재질 그림이 코드의 좌표와 맞물리는지. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VilleFaceArtTest {
    private val px = 352

    @Before fun load() = VilleFaceArt.load(ApplicationProvider.getApplicationContext<Application>())

    private fun image(draw: (Canvas) -> Unit): Bitmap = createBitmap(px, px).also { draw(Canvas(it)) }

    @Test fun ballFillsExactlyItsCircle() {
        val b = image { VilleFaceArt.ball(it, px.toFloat()) }
        val y = (px * VilleFaceArt.CENTER_Y).toInt()
        val r = (px * VilleFaceArt.RADIUS).toInt()
        assertTrue(Color.alpha(b[px / 2 - r + 3, y]) > 240 && Color.alpha(b[px / 2 + r - 3, y]) > 240)
        assertTrue(Color.alpha(b[px / 2 - r - 3, y]) < 15 && Color.alpha(b[px / 2 + r + 3, y]) < 15)
    }

    @Test fun earsAreDrawnOneByOne() {
        fun sides(b: Bitmap) = listOf(0 until px / 2, px / 2 until px).map { xs -> xs.any { x -> (0 until px).any { y -> Color.alpha(b[x, y]) > 200 } } }
        assertEquals(listOf(true, false), sides(image { VilleFaceArt.ears(it, px.toFloat(), right = false) }))
        assertEquals(listOf(false, true), sides(image { VilleFaceArt.ears(it, px.toFloat(), left = false) }))
    }

    @Test fun eyesShineOnDarkGlass() {
        val b = image { VilleFaceArt.draw(it, px.toFloat()) }
        fun light(x: Float, y: Float) = b[(px / 2 + x * 2).toInt(), (px * VilleFaceArt.CENTER_Y + y * 2).toInt()].let { Color.green(it) }
        assertTrue("눈", light(-6f, -6f) > 200)
        assertTrue("유리", light(-30f, 4f) < 60)
        assertTrue("몸", light(0f, 45f) > 150)
    }
}
