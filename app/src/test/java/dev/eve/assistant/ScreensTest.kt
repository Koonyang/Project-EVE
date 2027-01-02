package dev.eve.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performScrollTo
import dev.eve.assistant.ui.SETTINGS_ONBOARDING
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.ui.ChatScreen
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.ui.SETTINGS_MENU
import dev.eve.assistant.ui.SettingsHost
import okhttp3.mockwebserver.MockWebServer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val app: EveApp = ApplicationProvider.getApplicationContext()

    @Before fun setUp() = FakeKeyStore.install()

    /** 처음 설치한 상태에서 설정 화면이 하나도 죽지 않고 열린다. */
    @Test fun everySettingsScreenOpens() {
        var tab by mutableIntStateOf(SETTINGS_MENU)
        compose.setContent { EveTheme { SettingsHost(app, tab, onTab = { tab = it }, onBack = {}) } }
        for (t in 0..20) {
            compose.runOnIdle { tab = t }
            compose.waitForIdle()
            compose.onRoot().assertExists()
        }
    }

    @Test fun wrongAnswerIsCollectedFromTheChat() {
        app.controller.reset()
        app.controller.mistakes.clear()
        var settings by mutableStateOf(false)
        compose.setContent {
            EveTheme { if (settings) SettingsHost(app, 14, onTab = {}, onBack = {}) else ChatScreen(app.controller) }
        }
        compose.runOnIdle { app.controller.send("1000+234") }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("틀렸어요").performClick()
        compose.onNodeWithContentDescription("틀린 답 취소").assertExists()
        compose.runOnIdle { settings = true }
        compose.onNodeWithText("나: 1000+234", substring = true).assertExists()
        compose.onNodeWithText("모두 지우기").performClick()
        compose.onNodeWithText("아직 모은 답이 없어요.").assertExists()
    }

    @Test fun lifeLogIsFixedFromTheScreen() {
        app.lifeLog.replace(eve.core.life.LifeBook())
        app.lifeLog.run(eve.core.Action.LogEntry(eve.core.life.LifeKind.SPEND, "점심", "9천 원", eve.core.life.SpendCategory.FOOD))
        compose.setContent { EveTheme { SettingsHost(app, 15, onTab = {}, onBack = {}) } }
        compose.onNodeWithText("지출 9,000원 · 1건").assertExists()
        compose.onNodeWithText("  점심", substring = true).performClick()
        compose.onNodeWithText("9,000원").performTextReplacement("많이")
        compose.onNodeWithText("저장").performClick()
        waitUntil("못 읽는 금액 안내") { compose.waitForIdle(); compose.onAllNodesWithText("읽을 수 없음", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("많이").performTextReplacement("8천 원")
        compose.onNodeWithText("저장").performClick()
        waitUntil("고친 금액") { compose.waitForIdle(); compose.onAllNodesWithText("지출 8,000원 · 1건").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun pendingPaymentIsAnsweredFromTheScreen() {
        app.lifeLog.replace(eve.core.life.LifeBook())
        val p = eve.core.life.Payment("NH카드", eve.core.life.PayKind.CARD, "한빛상회", 59_000, java.time.LocalDate.now().toString(), "10:00", months = 3)
        app.lifeLog.edit { eve.core.life.PayDesk.receive(it, p, "1", true, 1, "a")!!.book to Unit }
        compose.setContent { EveTheme { SettingsHost(app, 15, onTab = {}, onBack = {}) } }
        compose.onNodeWithText("확인할 결제 1").assertExists()
        compose.onNodeWithText("적기").performClick()
        waitUntil("적힘") { compose.waitForIdle(); compose.onAllNodesWithText("지출 59,000원 · 1건").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("확인할 결제 1").fetchSemanticsNodes().let { org.junit.Assert.assertTrue(it.isEmpty()) }
    }

    @Test fun perkIsAddedFromTheScreen() {
        app.perks.replace(eve.core.perk.PerkBook())
        compose.setContent { EveTheme { SettingsHost(app, 16, onTab = {}, onBack = {}) } }
        compose.onNodeWithText("직접 추가").performClick()
        compose.onNodeWithText("이름").performTextReplacement("배민 쿠폰")
        compose.onNodeWithText("저장").performClick()
        waitUntil("빠진 것 안내") { compose.waitForIdle(); compose.onAllNodesWithText("무슨 혜택인지", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("혜택 (예: 10% 할인 최대 5천 원)").performTextReplacement("3천 원 할인")
        compose.onNodeWithText("저장").performClick()
        waitUntil("목록") { compose.waitForIdle(); compose.onAllNodesWithText("쿠폰  배민 쿠폰: 3천 원 할인 (어디서나)").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun barcodeIsTypedShownAndUsedUp() {
        app.perks.replace(eve.core.perk.PerkBook(listOf(eve.core.perk.Perk("c", eve.core.perk.PerkKind.COUPON, "빵 쿠폰", "4천 원 할인"))))
        var shown by androidx.compose.runtime.mutableStateOf(false)
        var closed = false
        compose.setContent { EveTheme { if (shown) dev.eve.assistant.perk.BarcodeScreen(app, null, {}, { closed = true }) else SettingsHost(app, 16, onTab = {}, onBack = {}) } }
        compose.onNodeWithText("쿠폰  빵 쿠폰: 4천 원 할인 (어디서나)").performClick()
        compose.onNodeWithText("바코드 번호").performTextReplacement("12")
        compose.onNodeWithText("저장").performClick()
        compose.onNodeWithText("영어·숫자 4자리 이상이어야 해요.", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("바코드 번호").performTextReplacement("1234 5678 9012")
        compose.onNodeWithText("저장").performClick()
        waitUntil("저장") { compose.waitForIdle(); app.perks.book.value!!.perks.single().code?.text == "123456789012" }
        compose.runOnIdle { shown = true }
        compose.onNodeWithText("1234 5678 9012").assertExists()
        compose.onNodeWithContentDescription("바코드").assertExists()
        compose.onNodeWithText("썼어요").performClick()
        org.junit.Assert.assertEquals(1, app.perks.book.value!!.perks.size)
        compose.onNodeWithText("한 번 더 누르면 지워요").performClick()
        waitUntil("지움") { compose.waitForIdle(); closed }
        org.junit.Assert.assertTrue(app.perks.book.value!!.perks.isEmpty())
    }

    @Test fun answerAppearsWhileBeingWritten() {
        val server = MockWebServer().apply { start() }
        app.settings.baseUrl = server.url("/v1").toString()
        app.settings.apiKey = "k"
        app.settings.model = "m"
        app.settings.talkMemoryEnabled = false
        fun chunk(t: String) = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"$t\"}}]}\n\n"
        server.enqueue(slowSse(chunk("먼저"), chunk(" 나중") + "data: [DONE]\n\n"))
        compose.setContent { EveTheme { ChatScreen(app.controller) } }
        compose.runOnIdle { app.controller.send("안녕") }
        waitUntil("쓰는 중인 글") { app.controller.draft.value == "먼저" }
        compose.onNodeWithText("먼저").assertExists()
        compose.onNodeWithContentDescription("답변 중지").assertExists()
        waitUntil("완성") { !app.controller.busy.value }
        compose.waitForIdle()
        compose.onNodeWithText("먼저 나중").assertExists()
        compose.onNodeWithContentDescription("보내기").assertExists()
        server.shutdown()
    }

    /** 스위치는 누르는 즉시 저장된다. */
    @Test fun switchesSaveAtOnce() {
        app.settings.ttsEnabled = true
        compose.setContent { EveTheme { SettingsHost(app, 0, onTab = {}, onBack = {}) } }
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.runOnIdle { org.junit.Assert.assertFalse(app.settings.ttsEnabled) }
    }

    /** 글자 칸을 고치고 그냥 나가면 묻고, 원래대로 되돌렸거나 저장했으면 안 묻는다. */
    @Test fun unsavedTextIsAskedAbout() {
        app.settings.assistantName = "빌레"
        var tab by mutableIntStateOf(2)
        compose.setContent { EveTheme { SettingsHost(app, tab, onTab = { tab = it }, onBack = {}) } }
        compose.onNodeWithText("빌레").performTextReplacement("하늘")
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.onNodeWithText("저장하지 않고 나갈까요?").assertExists()
        compose.onNodeWithText("계속 고치기").performClick()
        compose.onNodeWithText("하늘").performTextReplacement("빌레")
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(SETTINGS_MENU, tab) }

        compose.runOnIdle { tab = 2 }
        compose.onNodeWithText("빌레").performTextReplacement("하늘")
        compose.onNodeWithText("저장").performClick()
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(SETTINGS_MENU, tab)
            org.junit.Assert.assertEquals("하늘", app.settings.assistantName)
            app.settings.assistantName = "빌레"
        }
    }

    @Test fun leavingWithoutSavingDropsTheText() {
        app.settings.assistantName = "빌레"
        var tab by mutableIntStateOf(2)
        compose.setContent { EveTheme { SettingsHost(app, tab, onTab = { tab = it }, onBack = {}) } }
        compose.onNodeWithText("빌레").performTextReplacement("하늘")
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.onNodeWithText("그냥 나가기").performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(SETTINGS_MENU, tab)
            org.junit.Assert.assertEquals("빌레", app.settings.assistantName)
        }
    }

    /** 목소리 등록 없이 이름 호출을 켜면 먼저 등록하라고 알려 준다. */
    @Test fun wakeWithoutEnrollmentIsExplained() {
        app.settings.wakeEnabled = false
        compose.setContent { EveTheme { SettingsHost(app, 2, onTab = {}, onBack = {}) } }
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.onNodeWithText("목소리를 등록해 주세요", substring = true).assertExists()
        app.settings.wakeEnabled = false
    }

    /** 시작 안내는 AI 연결부터 시키고, 다녀오면 끝난 표시를 하고 다음 단계로 넘어간다. */
    @Test fun setupLeadsToTheNextStep() {
        app.settings.apiKey = ""
        app.settings.model = "m"
        var tab by mutableIntStateOf(SETTINGS_ONBOARDING)
        compose.setContent { EveTheme { SettingsHost(app, tab, onTab = { tab = it }, onBack = {}) } }
        compose.onAllNodesWithContentDescription("완료").assertCountEquals(0)
        compose.onNodeWithText("AI 연결하기").performClick()
        compose.onNodeWithText("API 키").performScrollTo().performTextReplacement("k")
        compose.onNodeWithText("저장").performScrollTo().performClick()
        compose.onNodeWithContentDescription("뒤로").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(SETTINGS_ONBOARDING, tab) }
        compose.onAllNodesWithContentDescription("완료").assertCountEquals(1)
        compose.onNodeWithText("AI 연결하기").assertDoesNotExist()
        compose.onNodeWithText("아직 필요한 권한: 마이크", substring = true).assertExists()
    }
}
