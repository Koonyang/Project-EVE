package dev.eve.assistant

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.eve.assistant.compare.CompareReportActivity
import dev.eve.assistant.ui.CompareScreen
import dev.eve.assistant.ui.EveTheme
import eve.core.compare.Fact
import eve.core.compare.Section
import eve.core.compare.Side
import eve.core.compare.SitePrice
import eve.core.compare.Source
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class CompareScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: EveApp = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        FakeKeyStore.install()
        app.compare.store.book.value.reports.forEach { app.compare.store.remove(it.id) }
    }

    private val full = compareReport("full").copy(
        a = Side("버즈", listOf(SitePrice(29_900, 1)), pros = listOf(Fact("통화가 또렷함", 2))),
        sources = listOf(Source(1, "버즈 가게", "https://a.kr/1", "2026-12-20"), Source(2, "버즈 후기", "https://b.kr/2")),
        sections = listOf(Section("사용자 평가", "통화가 좋다는 말이 많아요.", listOf(2))), partial = true,
    )

    private fun list(block: () -> Unit) {
        shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { s ->
            s.onActivity { a -> a.setContent { EveTheme { CompareScreen(app) } } }
            block()
        }
    }
    private fun open(id: String, block: () -> Unit) =
        ActivityScenario.launch<CompareReportActivity>(CompareReportActivity.intent(app, id)).use { block() }

    @Test fun reportShowsEverythingWithSources() {
        app.compare.store.add(full)
        open("full") {
            for (t in listOf("버즈 쪽이 나아요.", "일부만 확인했어요.", "통화가 또렷함 [2]",
                "웹에서 찾은 가격이라 지금 값과 다를 수 있어요.", "사용자 평가", "통화가 좋다는 말이 많아요. [2]",
                "1 버즈 가게", "a.kr, 2026-12-20", "2 버즈 후기")) compose.onNodeWithText(t).performScrollTo().assertExists()
            compose.onAllNodesWithText("29,900원 [1]").assertCountEquals(2) // 맞대결과 가게별 가격
            // 에어팟의 가격·별점·장점·단점과 버즈의 별점·단점
            compose.onAllNodesWithText("확인 못 함").assertCountEquals(6)
        }
    }

    @Test fun sourceOpensInTheBrowser() {
        app.compare.store.add(full)
        open("full") {
            compose.onNodeWithText("2 버즈 후기").performScrollTo().performClick()
            compose.waitForIdle()
            val i = shadowOf(app).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW to "https://b.kr/2", i.action to i.dataString)
        }
    }

    @Test fun strangeLinksAreNotOpened() {
        app.compare.store.add(full.copy(sources = listOf(Source(1, "이상한 곳", "intent://x#Intent;end"))))
        open("full") {
            compose.onNodeWithText("1 이상한 곳").performScrollTo().performClick()
            compose.waitForIdle()
            assertNull(shadowOf(app).nextStartedActivity)
        }
    }

    @Test fun listOpensAndDeletes() {
        app.compare.store.add(full)
        list {
            compose.onNodeWithText("버즈 vs 에어팟").performClick()
            compose.onNodeWithText("사용자 평가").assertExists()
            compose.onNodeWithText("삭제").performScrollTo().performClick()
            compose.onNodeWithText("지우기").performClick()
            waitUntil("지워짐") { compose.waitForIdle(); app.compare.store.book.value.reports.isEmpty() }
            compose.waitForIdle()
            compose.onNodeWithText("아직 비교한 것이 없어요. \"에어팟이랑 버즈 비교해 줘\"라고 해 보세요.").assertExists()
        }
    }

    @Test fun deletedReportSaysSo() = open("없음") { compose.onNodeWithText("지운 레포트예요.").assertExists() }

    @Test fun eachNotificationOpensItsOwnReport() {
        app.compare.done(compareReport("one"))
        app.compare.done(compareReport("two", a = "다이슨"))
        val nm = app.getSystemService(NotificationManager::class.java)
        val opened = nm.activeNotifications.filter { it.tag == "compare" }.map { shadowOf(it.notification.contentIntent).savedIntent }
        assertEquals(setOf(CompareReportActivity::class.java.name), opened.map { it.component!!.className }.toSet())
        assertEquals(setOf("one", "two"), opened.map { it.getStringExtra("report") }.toSet())
    }

    @Test fun brokenFileIsExplainedAndCanBeDropped() {
        val bad = File(app.filesDir, "compare.bad")
        bad.writeText("깨짐")
        try {
            val store = dev.eve.assistant.data.CompareStore(app, app.settings)
            shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, ComponentActivity::class.java))
            ActivityScenario.launch(ComponentActivity::class.java).use { s ->
                s.onActivity { a -> a.setContent { EveTheme { dev.eve.assistant.ui.LostReports(store) } } }
                compose.onNodeWithText("새로 시작").performClick()
                waitUntil("치움") { compose.waitForIdle(); !store.lost.value }
                compose.waitForIdle()
                compose.onNodeWithText("새로 시작").assertDoesNotExist()
            }
        } finally { bad.delete() }
    }
}
