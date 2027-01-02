package dev.eve.assistant

import android.content.Intent
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.food.Food
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.ui.SettingsHost
import dev.eve.assistant.widget.BarPanel
import dev.eve.assistant.widget.PanelContent
import eve.core.card.BarCard
import eve.core.card.BarRow
import eve.core.food.FoodAsk
import eve.core.food.FoodData
import eve.core.food.FoodMart
import eve.core.food.FoodText
import eve.core.food.MartMenus
import eve.core.food.Menu
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class FoodTest {
    @get:Rule val compose = createComposeRule()
    private val app: EveApp = ApplicationProvider.getApplicationContext()
    private val day = LocalDate.of(2027, 1, 2)
    private var data: FoodData? = FoodData(1, null, mapOf("topmart" to MartMenus("탑마트", (1..6).map { Menu("메뉴$it", score = 10.0 - it, sale = listOf("재료$it")) })))
    private val food = Food(app, { day }) { data }
    private fun ask() = runBlocking { food.answer(FoodAsk()) }

    @Before fun setUp() { FakeKeyStore.install(); app.settings.foodMarts = FoodMart.DEFAULT; app.settings.foodRecent = null }

    @Test fun askingAgainBringsOtherMenus() {
        val first = ask()
        assertTrue(listOf("메뉴1", "메뉴2", "메뉴3").all { it in first })
        val next = ask()
        assertTrue(listOf("메뉴4", "메뉴5", "메뉴6").all { it in next })
    }

    @Test fun saysSoWhenItCannot() {
        data = null
        assertEquals(FoodText.FAILED, ask())
        app.settings.foodMarts = emptySet()
        assertEquals(FoodText.NO_MART, ask())
    }

    @Test fun martsArePickedInSettings() {
        compose.setContent { EveTheme { SettingsHost(app, 22, onTab = {}, onBack = {}) } }
        compose.onAllNodes(isToggleable())[FoodMart.EMART24.ordinal].performClick()
        compose.waitForIdle()
        assertEquals(setOf(FoodMart.TOPMART), app.settings.foodMarts)
    }

    @Test fun tappingTheCardOpensTheSite() {
        val card = BarCard("오늘 뭐 먹지", rows = listOf(BarRow("떡볶이 · 탑마트 떡 할인")), link = "https://koonyang.github.io/martestro/")
        compose.setContent { EveTheme { PanelContent(app, BarPanel.Info(card), {}, {}) } }
        compose.onNodeWithText("떡볶이 · 탑마트 떡 할인").performClick()
        compose.waitForIdle()
        val i = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW to card.link, i.action to i.dataString)
    }
}
