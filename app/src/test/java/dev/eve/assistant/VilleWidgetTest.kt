package dev.eve.assistant

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.IntentFilter
import android.graphics.Rect
import android.speech.RecognitionService
import android.view.View
import android.widget.ImageView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.wake.MicShare
import dev.eve.assistant.widget.VilleBarActivity
import dev.eve.assistant.widget.VilleWidget
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xhdpi")
class VilleWidgetTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val manager = AppWidgetManager.getInstance(app)

    @Before fun setUp() {
        FakeKeyStore.install()
        app.controller.reset()
        app.settings.ttsEnabled = false
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // 폰에 깔린 음성 인식기 하나.
        val recognizer = ComponentName("test.recognizer", "test.recognizer.Service")
        shadowOf(app.packageManager).addServiceIfNotPresent(recognizer)
        shadowOf(app.packageManager).addIntentFilterForService(recognizer, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    private fun open(widget: Int = AppWidgetManager.INVALID_APPWIDGET_ID) = ActivityScenario.launch<VilleBarActivity>(
        VilleBarActivity.intent(app, widget).apply { sourceBounds = Rect(200, 800, 360, 960) })

    private fun ActivityScenario<VilleBarActivity>.finishing(): Boolean {
        var done = false
        onActivity { done = it.isFinishing }
        return done
    }

    @Test fun tappingTheWidgetOpensTheBarAtItsPlace() {
        val id = shadowOf(manager).createWidget(VilleWidget::class.java, R.layout.ville_widget)
        val satellite = shadowOf(manager).getViewFor(id).findViewById<View>(R.id.satellite) as ImageView
        assertTrue(VilleWidget.placed(app))
        satellite.performClick()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(ComponentName(app, VilleBarActivity::class.java), started.component)
        assertEquals(id, started.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
    }

    /** 위젯을 누른 것만으로 듣기가 시작된다. */
    @Test fun openingStartsTheMicAtOnce() {
        ShadowSpeechRecognizer.reset()
        open().use {
            waitUntil("듣기 시작") { ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null }
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnReadyForSpeech(android.os.Bundle())
            compose.waitForIdle()
            compose.onNodeWithText("빌레가 강철 귀를 쫑긋 세우는 중…").assertExists()
        }
    }

    private fun ActivityScenario<VilleBarActivity>.tap(x: Float, y: Float) = onActivity {
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP))
            android.view.MotionEvent.obtain(now, now, action, x, y, 0).let { e -> it.dispatchTouchEvent(e); e.recycle() }
    }

    private fun ActivityScenario<VilleBarActivity>.openedApp(): Boolean {
        var opened = false
        onActivity { opened = it.isFinishing && shadowOf(it).nextStartedActivity?.component == ComponentName(app, MainActivity::class.java) }
        return opened
    }

    @Test fun secondQuickTapOnTheFaceOpensTheApp() {
        open().use { s -> s.tap(280f, 880f); assertTrue(s.openedApp()) }
        assertTrue(MicShare.holders.value.isEmpty())
    }

    @Test fun secondTapThatReachesTheWidgetOpensTheApp() {
        open().use { s ->
            s.onActivity { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, VilleBarActivity.intent(app, 0)) }
            assertTrue(s.openedApp())
        }
    }

    /** 늦게 누르면 듣기를 멈추려는 것이고, 얼굴 밖은 닫으려는 것이다. */
    @Test fun lateOrOutsideTapDoesNotOpenTheApp() {
        open().use { s -> s.tap(20f, 200f); assertFalse(s.openedApp()) }
        open().use { s ->
            org.robolectric.shadows.ShadowLooper.idleMainLooper(600, java.util.concurrent.TimeUnit.MILLISECONDS)
            s.tap(280f, 880f)
            assertFalse(s.openedApp())
        }
    }

    @Test fun missingMicPermissionIsAskedRightAway() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        open().use { s ->
            s.onActivity { assertEquals(listOf(Manifest.permission.RECORD_AUDIO), shadowOf(it).lastRequestedPermission.requestedPermissions.toList()) }
        }
    }

    @Test fun barAnswersThenShrinksByItself() {
        ShadowSpeechRecognizer.reset()
        compose.mainClock.autoAdvance = false
        open().use { s ->
            compose.mainClock.advanceTimeBy(1_500)
            assertTrue(MicShare.holders.value.isNotEmpty())
            waitUntil("듣기 시작") { compose.mainClock.advanceTimeByFrame(); ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null }
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(android.os.Bundle().apply {
                putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("1000+234"))
            })
            waitUntil("답") { compose.mainClock.advanceTimeByFrame(); compose.onAllNodes(hasText("1,234", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            waitUntil("저절로 닫힘") { compose.mainClock.advanceTimeBy(500); tick(); s.finishing() }
        }
        assertTrue(MicShare.holders.value.isEmpty())
        assertFalse(app.gate.uiVisible)
    }

    @Test fun confirmIsAnsweredFromTheBar() {
        open().use { s ->
            var sent: Boolean? = null
            s.onActivity { app.scope.launch { sent = app.gate.ask("문자 보내기", "엄마(010-0000-0000)") } }
            compose.waitForIdle()
            compose.onNodeWithText("엄마(010-0000-0000)").assertExists()
            compose.onNodeWithText("실행").performClick()
            waitUntil("보내기") { sent == true }
        }
    }

    /** 바코드는 바 안에 뜨고, 새로 시키면 사라지며, 누르면 큰 화면이 열린다. */
    @Test fun barcodeShowsInsideTheBar() {
        val perk = eve.core.perk.Perk("c", eve.core.perk.PerkKind.entries.first(), "빵집", "", code = eve.core.perk.Barcode("CODE_128", "12345678"))
        open().use { s ->
            s.onActivity { assertTrue(app.controller.stage!!.barcode(perk)) }
            compose.waitForIdle()
            s.onActivity { assertEquals(1f, it.window.attributes.screenBrightness) }
            compose.onNodeWithText("1234 5678").assertExists()
            s.onActivity { app.controller.stage!!.clear() }
            compose.waitForIdle()
            compose.onNodeWithText("1234 5678").assertDoesNotExist()
            s.onActivity { assertEquals(-1f, it.window.attributes.screenBrightness); app.controller.stage!!.barcode(perk) }
            compose.waitForIdle()
            compose.onNodeWithText("1234 5678").performClick()
            compose.waitForIdle()
            s.onActivity { assertEquals(ComponentName(app, dev.eve.assistant.perk.BarcodeActivity::class.java), shadowOf(it).nextStartedActivity.component) }
        }
        assertEquals(null, app.controller.stage)
    }

    @Test fun toolResultBecomesACard() {
        app.lifeLog.replace(eve.core.life.LifeBook())
        app.lifeLog.run(eve.core.Action.LogEntry(eve.core.life.LifeKind.SPEND, "점심", "9천 원", eve.core.life.SpendCategory.FOOD))
        app.lifeLog.run(eve.core.Action.LogEntry(eve.core.life.LifeKind.SPEND, "택시", "3천 원", eve.core.life.SpendCategory.TRANSPORT))
        val card = eve.core.life.LifeText.card(app.lifeLog.book.value!!, eve.core.life.LifeQuery(eve.core.life.LifeKind.SPEND, eve.core.life.LifePeriod.Named.THIS_MONTH), java.time.LocalDate.now())!!
        open().use { s ->
            s.onActivity { app.controller.stage!!.card(card) }
            compose.waitForIdle()
            compose.onNodeWithText("12,000원").assertExists()
            compose.onNodeWithText("교통").assertExists()
        }
    }

    @Test fun longAnswerOpensUpInFull() {
        ShadowSpeechRecognizer.reset()
        open().use { s ->
            val long = (1..12).joinToString("\n") { "${it}번째 줄" } // 테스트에서는 글자 폭이 없어 줄바꿈으로 늘린다
            waitUntil("듣기 시작") { ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null }
            shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnError(android.speech.SpeechRecognizer.ERROR_NO_MATCH)
            compose.waitForIdle()
            s.onActivity { app.controller.notice(long) }
            compose.waitForIdle()
            compose.onNodeWithText(long).assertExists()
            compose.onNodeWithText("빌레").assertExists()
        }
    }

    @Test fun tappingOutsideClosesIt() {
        open().use { s ->
            compose.waitForIdle()
            compose.onNode(androidx.compose.ui.test.hasClickAction() and hasLabel("닫기")).performClick()
            waitUntil("닫힘") { compose.waitForIdle(); tick(); s.finishing() }
        }
    }

    /** 빌레가 나와 있는 동안 위성을 숨기고, 다 사라진 뒤에 되돌린다. 얼굴이 둘로 보이지 않게. */
    @Config(shadows = [PartialWidgets::class])
    @Test fun satelliteHidesOnlyWhileTheBarIsOut() {
        val id = shadowOf(manager).createWidget(VilleWidget::class.java, R.layout.ville_widget)
        fun alpha() = (shadowOf(manager).getViewFor(id).findViewById<View>(R.id.satellite) as ImageView).imageAlpha
        open(id).use { s ->
            compose.waitForIdle()
            assertEquals("나와 있는 동안", 0, alpha())
            compose.onNode(androidx.compose.ui.test.hasClickAction() and hasLabel("닫기")).performClick()
            if (!s.finishing()) assertEquals("들어가는 동안", 0, alpha())
            waitUntil("닫힘") { compose.waitForIdle(); tick(); s.finishing() }
            assertEquals("들어간 뒤", 255, alpha())
        }
        // 앱을 열며 바로 닫혀도 되돌린다.
        open(id).use { s ->
            assertEquals(0, alpha())
            s.onActivity { it.finish() }
            assertEquals(255, alpha())
        }
    }

    /** 화면 시계를 조금 흘린다. */
    private fun tick() = org.robolectric.shadows.ShadowLooper.idleMainLooper(150, java.util.concurrent.TimeUnit.MILLISECONDS)

    private fun hasLabel(label: String) = androidx.compose.ui.test.SemanticsMatcher("누르면 $label") {
        it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnClick) { null }?.label == label
    }
}

/** Robolectric은 위젯의 일부만 바꾸는 호출을 무시해서 채워 넣는다. */
@org.robolectric.annotation.Implements(AppWidgetManager::class)
class PartialWidgets : org.robolectric.shadows.ShadowAppWidgetManager() {
    @org.robolectric.annotation.Implementation
    fun partiallyUpdateAppWidget(id: Int, views: android.widget.RemoteViews) =
        AppWidgetManager.getInstance(ApplicationProvider.getApplicationContext()).updateAppWidget(id, views) // 화면마다 관리자가 따로라 위젯을 만든 쪽에 넘긴다
}
