package dev.eve.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.Sensor
import android.hardware.SensorManager
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.exec.GaugeHandler
import dev.eve.assistant.exec.Launcher
import dev.eve.assistant.gauge.GaugeActivity
import eve.core.Action
import eve.core.gauge.CountOp
import eve.core.gauge.Direction
import eve.core.gauge.GaugeKind
import eve.core.gauge.GaugeText
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GaugeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val handler = GaugeHandler(app, Launcher(app) {}, SecureSettings(app))

    @Before fun setUp() {
        app.settings.counter = 0
        shadowOf(app.getSystemService(SensorManager::class.java)).addSensor(ShadowSensor.newInstance(Sensor.TYPE_ROTATION_VECTOR))
    }

    private fun open(k: GaugeKind) = Robolectric.buildActivity(GaugeActivity::class.java, GaugeActivity.intent(app, k)).setup()

    @Test fun volumeKeysCountOnlyOnTheCounter() {
        val a = open(GaugeKind.COUNTER).get()
        fun press(key: Int) = a.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_UP)); press(KeyEvent.KEYCODE_VOLUME_UP); press(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertEquals(1, app.settings.counter)
        assertEquals("계수기 4예요.", runBlocking { handler.run(Action.Count(CountOp.ADD, 3)) })
        compose.onNodeWithText("4").assertExists()
        compose.onNodeWithText("0으로").performClick()
        compose.onNodeWithText("0").assertExists()
        compose.onNodeWithText("수평기").performClick()
        compose.onNodeWithText("지금을 0으로").assertExists()
        press(KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(0, app.settings.counter)
        assertFalse(a.isFinishing)
    }

    @Test fun silentSensorSaysSo() {
        assertEquals(GaugeText.NO_SENSOR, runBlocking { handler.run(Action.FindDirection(Direction.N)) })
    }

    @Test fun everyGaugeDraws() {
        val out = File("build/gauge").apply { mkdirs() }
        for (k in GaugeKind.entries) {
            val c = open(k)
            compose.waitForIdle()
            val image = Bitmap.createBitmap(720, 1560, Bitmap.Config.ARGB_8888)
            c.get().window.decorView.draw(Canvas(image))
            assertTrue((0 until 720 * 1560 step 7).map { image.getPixel(it % 720, it / 720) }.distinct().size > 5, k.name)
            File(out, "${k.wire}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            c.pause().stop().destroy()
        }
    }

    @Test fun cardFitIsRemembered() {
        app.settings.rulerScale = 1f
        open(GaugeKind.RULER)
        compose.onNodeWithText("맞추기").performClick()
        compose.onNodeWithText("+").performClick()
        compose.onNodeWithText("저장").performClick()
        compose.onNodeWithText("맞추기").assertExists()
        assertEquals(1.002f, app.settings.rulerScale, 1e-4f)
    }
}
