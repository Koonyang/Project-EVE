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
        app.getSharedPreferences("ville_widget", 0).edit().putFloat("scale", 1f).commit()
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch<VilleBarActivity>(VilleBarActivity.intent(app, 0).apply { sourceBounds = Rect(left, 200, left + 160, 360) }).use { s ->
            val image = createBitmap(720, 400)
            // 창이 열리는 동안은 비어 있다. 홈이 창을 줄였다 키워도 작은 빌레가 보이지 않는다.
            repeat(10) {
                compose.mainClock.advanceTimeByFrame()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                image.eraseColor(Color.TRANSPARENT)
                s.onActivity { a -> a.window.decorView.draw(Canvas(image)) }
                assertTrue("열리는 중: $it", Color.alpha(image[left + 80, 336]) == 0)
            }
            s.onActivity { it.onEnterAnimationComplete() }
            var grown = 0
            for (frame in 0..40) {
                compose.mainClock.advanceTimeByFrame()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                if (frame < 2) continue
                image.eraseColor(Color.TRANSPARENT)
                s.onActivity { it.window.decorView.draw(Canvas(image)) }
                // 위젯 얼굴의 아래쪽 하얀 몸.
                assertTrue("$left: $frame", Color.alpha(image[left + 80, 336]) == 255)
                grown = (0 until 720).count { Color.alpha(image[it, 290]) == 255 }
            }
            assertTrue("다 늘어남: $grown", grown > 500)
        }
    }

    @Test fun bodyNeverVanishesWhileStretchingRight() = stretch(40)
    @Test fun bodyNeverVanishesWhileStretchingLeft() = stretch(520)
}
