package dev.eve.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.widget.BarPanel
import dev.eve.assistant.widget.PanelContent
import eve.core.Action
import eve.core.card.BarCards
import java.io.File
import java.time.LocalDate
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 위젯의 브리핑이 글자만이 아니라 게이지와 날씨 그림으로 나오는지 실제 그림으로 본다. 그림은 build/brief-card.png. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BriefCardDrawTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun gaugesAndSkyAreDrawn() {
        val app = compose.activity.application as EveApp
        val text = "원신 레진 89/200 · 내일 3:38에 꽉 참\n실버 팰리스 기력 103/240 · 내일 2:37에 꽉 참\n11:31에 본 값 기준\n1월 2일 토요일 · -6~3° · 맑음\n" +
            "일정  15:00 치과 (14:20 출발)\n\u3000\u3000  19:00 지수랑 저녁\n혜택  CU 쿠폰 오늘까지\n지출  어제 23,000원 · 이번 달 28,000원"
        val card = assertNotNull(BarCards.of(Action.DailyBrief, text, { null }, LocalDate.of(2027, 1, 2)))
        compose.setContent { EveTheme { Box(Modifier.width(304.dp).background(Color(0xFF1F242C)).padding(14.dp)) { PanelContent(app, BarPanel.Info(card), {}, {}) } } }
        compose.waitForIdle()
        compose.onNodeWithText("내일 2:37에 꽉 참 · 11:31에 본 값 기준").assertIsDisplayed()
        val view = compose.activity.window.decorView
        val image = createBitmap(view.width, view.height)
        compose.runOnUiThread { view.draw(Canvas(image)) }
        File("build/brief-card.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun count(color: Int) = (0 until image.height step 3).sumOf { y -> (0 until image.width step 3).count { x -> image[x, y] == color } }
        assertTrue(count(0xFFA1D1FC.toInt()) > 500, "게이지")
        assertTrue(count(0xFFFFC857.toInt()) > 100, "해")
    }
}
