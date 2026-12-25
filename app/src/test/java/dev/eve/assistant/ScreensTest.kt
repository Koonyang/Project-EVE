package dev.eve.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
        for (t in 0..14) {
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
        waitUntil("완성") { !app.controller.busy.value }
        compose.waitForIdle()
        compose.onNodeWithText("먼저 나중").assertExists()
        server.shutdown()
    }
}
