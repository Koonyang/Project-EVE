package dev.eve.assistant

import android.Manifest
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.widget.VilleBarActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** 늘어나는 모든 순간에 몸이 그려지는지 실제 그림으로 본다. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VilleBarDrawTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: EveApp = ApplicationProvider.getApplicationContext()

    private fun stretch(left: Int) {
        FakeKeyStore.install()
        app.settings.ttsEnabled = false
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch<VilleBarActivity>(VilleBarActivity.intent(app, 0).apply { sourceBounds = Rect(left, 200, left + 160, 360) }).use { s ->
            val image = createBitmap(720, 400)
            var grown = 0
            for (frame in 0..40) {
                compose.mainClock.advanceTimeByFrame()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                if (frame < 2) continue
                image.eraseColor(Color.TRANSPARENT)
                s.onActivity { it.window.decorView.draw(Canvas(image)) }
                // 누르자마자 위성 자리에서 나와 내내 그 자리를 덮는다.
                assertTrue("$left: $frame", Color.alpha(image[left + 80, 280]) == 255)
                grown = (0 until 720).count { Color.alpha(image[it, 290]) == 255 }
            }
            assertTrue("다 늘어남: $grown", grown > 500)

            // 닫으면 멈칫하지 않고 계속 작아져, 위젯 속 얼굴과 같은 크기가 되면 창이 닫힌다.
            s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            val sizes = mutableListOf<Int>()
            var closed = false
            while (!closed && sizes.size < 60) {
                compose.mainClock.advanceTimeByFrame()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                image.eraseColor(Color.TRANSPARENT)
                s.onActivity { it.window.decorView.draw(Canvas(image)); closed = it.isFinishing }
                sizes += (0 until 400 step 2).sumOf { y -> (0 until 720 step 2).count { x -> Color.alpha(image[x, y]) > 0 } }
            }
            assertTrue("닫힘: $sizes", closed)
            // 반지름 15.9dp(약 32px)인 원과 귀. 두 칸에 하나씩 셌다.
            assertTrue("남은 크기: $sizes", sizes.last() in 780..960)
            val shrinking = sizes.dropWhile { it > sizes.first() * 0.9 }.dropLastWhile { it == sizes.last() }
            assertTrue("멈칫: $sizes", shrinking.zipWithNext().all { (a, b) -> b < a })
            assertTrue("다 줄고도 남음: $sizes", sizes.takeLastWhile { it == sizes.last() }.size <= 3)
        }
    }

    @Test fun bodyNeverVanishesWhileStretchingRight() = stretch(40)
    @Test fun bodyNeverVanishesWhileStretchingLeft() = stretch(520)
}
