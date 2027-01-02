package dev.eve.assistant

import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.data.SecureSettings
import eve.core.ChatMessage
import eve.core.FallbackHold
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 설정에 넣은 예비 서비스가 실제로 불리고, 키가 그대로 저장되지 않는지. */
@RunWith(RobolectricTestRunner::class)
class BackupServiceSettingsTest {
    @After fun reset() = FallbackHold.shared.reset()

    @Test fun savedServiceAnswersWhenMainIsUsedUp() {
        FakeKeyStore.install()
        val app: EveApp = ApplicationProvider.getApplicationContext()
        val s: SecureSettings = app.settings
        MockWebServer().use { main -> MockWebServer().use { other ->
            main.enqueue(MockResponse().setResponseCode(429))
            other.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"role":"assistant","content":"예비"}}]}"""))
            s.baseUrl = main.url("/v1").toString(); s.model = "m"; s.apiKey = "k1"; s.fallbackModel = ""
            s.spareUrl = other.url("/v1").toString(); s.spareModel = "svc"; s.spareKey = "plain-spare-key"
            try {
                assertEquals("예비", runBlocking { s.chatClient().complete(listOf(ChatMessage("user", "hi")), emptyList()).content })
                val dir = java.io.File(app.applicationInfo.dataDir, "shared_prefs")
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                waitUntil("설정 저장") { dir.listFiles().orEmpty().any { "spare_key" in it.readText() } }
                assertTrue(dir.listFiles().orEmpty().none { "plain-spare-key" in it.readText() })
            } finally { s.spareKey = "" }
        } }
    }
}
